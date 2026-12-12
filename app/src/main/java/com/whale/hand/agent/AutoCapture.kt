package com.whale.hand.agent

import android.os.Handler
import android.os.Looper
import com.whale.hand.service.AgentAccessibilityService
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

object AutoCapture {

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var capturedCount: Int = 0
        private set

    @Volatile
    var lastIngestInfo: String = ""
        private set

    private var service: AgentAccessibilityService? = null
    private var lastDumpHash = 0
    private var lastCaptureId = ""
    private var lastClickText = ""
    private var lastClickAt = 0L
    private val handler = Handler(Looper.getMainLooper())

    fun start(svc: AgentAccessibilityService) {
        service = svc
        running = true
        capturedCount = 0
        lastDumpHash = 0
        lastCaptureId = ""
        lastClickText = ""
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    fun onWindowChanged() {
        if (!running) return
        val svc = service ?: return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ captureNow(svc) }, 1000)
    }

    fun onUserClick(text: String) {
        if (!running) return
        if (text.isBlank()) return
        lastClickText = text.take(60)
        lastClickAt = System.currentTimeMillis()
    }

    private fun captureNow(svc: AgentAccessibilityService) {
        if (!running) return
        thread(name = "auto-capture") {
            runCatching {
                if (!running) return@runCatching
                val pkg = svc.lastPackage
                if (pkg.startsWith("com.whale.hand")) return@runCatching
                val tree = svc.dumpStable(1500)
                if (tree.isBlank()) return@runCatching
                val hash = tree.hashCode()
                if (hash == lastDumpHash) return@runCatching
                val jpeg = svc.screenshotJpeg(85) ?: return@runCatching
                lastDumpHash = hash
                val base = svc.getExternalFilesDir("package_capture") ?: return@runCatching
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                var dir = File(base, ts)
                var n = 1
                while (dir.exists()) {
                    n++
                    dir = File(base, ts + "_" + n)
                }
                dir.mkdirs()
                File(dir, "screenshot.jpg").writeBytes(jpeg)
                File(dir, "dump.txt").writeText(tree)
                val meta = JSONObject().apply {
                    put("package", svc.lastPackage)
                    put("time", dir.name)
                    put("pageName", "")
                    put("dumpChars", tree.length)
                    put("source", "auto")
                    put("lastClick", lastClickText)
                    put("lastClickAt", lastClickAt)
                    put("prevCaptureId", lastCaptureId)
                }
                File(dir, "meta.json").writeText(meta.toString(2))
                val prevId = lastCaptureId
                val clickText = lastClickText
                lastCaptureId = dir.name
                lastClickText = ""
                capturedCount++

                runCatching {
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
                    val sw = opts.outWidth.takeIf { it > 0 } ?: 1260
                    val sh = opts.outHeight.takeIf { it > 0 } ?: 2800
                    val res = AutoPackageBuilder.ingest(
                        ctx = svc,
                        screenshot = jpeg,
                        dump = tree,
                        appPackage = pkg,
                        captureId = dir.name,
                        prevCaptureId = prevId,
                        lastClick = clickText,
                        screenW = sw,
                        screenH = sh
                    )
                    if (res != null) {
                        lastIngestInfo = "已入包体：" + res.pageName +
                            (if (res.edgeAdded) "（+1 边）" else "")
                    }
                }
            }
        }
    }
}