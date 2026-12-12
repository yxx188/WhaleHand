package com.whale.hand.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

object AutoPackageBuilder {

    private val rx = Regex("""#(\d+) \[(TAP|TEXT|INPUT)\]\s*(\S*) d(\d+) text="([^"]*)" center=\((\d+),(\d+)\) size=(\d+)x(\d+)""")

    data class IngestResult(val pageId: String, val pageName: String, val edgeAdded: Boolean)

    fun ingest(
        ctx: Context,
        screenshot: ByteArray,
        dump: String,
        appPackage: String,
        captureId: String,
        prevCaptureId: String,
        lastClick: String,
        screenW: Int,
        screenH: Int
    ): IngestResult? = runCatching {
        if (appPackage.isBlank() || dump.isBlank()) return null
        val pkgId = "auto_" + appPackage.substringAfterLast('.').replace(Regex("[^a-zA-Z0-9_]"), "")
        val dir = File(ctx.filesDir, "packages/$pkgId")
        File(dir, "pages").mkdirs()
        File(dir, "refs").mkdirs()

        val features = JSONArray()
        var taps = 0
        val screenWf = screenW.toFloat().coerceAtLeast(1f)
        val screenHf = screenH.toFloat().coerceAtLeast(1f)
        for (line in dump.lines()) {
            val m = rx.find(line) ?: continue
            val g = m.groupValues
            val kind = g[2]
            if (kind == "TEXT") continue
            val text = g[5].trim().take(40)
            val cx = g[6].toFloat(); val cy = g[7].toFloat()
            val w = g[8].toFloat(); val h = g[9].toFloat()
            if (w <= 0f || h <= 0f) continue
            if (w * h > screenWf * screenHf * 0.85f) continue
            val bounds = JSONArray().apply {
                put(((cx - w / 2) / screenWf).coerceIn(0f, 1f).toDouble())
                put(((cy - h / 2) / screenHf).coerceIn(0f, 1f).toDouble())
                put(((cx + w / 2) / screenWf).coerceIn(0f, 1f).toDouble())
                put(((cy + h / 2) / screenHf).coerceIn(0f, 1f).toDouble())
            }
            features.put(JSONObject().apply {
                put("type", if (kind == "INPUT") "input" else "tap")
                put("text", text)
                put("bounds", bounds)
            })
            taps++
            if (taps >= 80) break
        }
        if (taps == 0) return null

        val bmp = BitmapFactory.decodeByteArray(screenshot, 0, screenshot.size) ?: return null
        val w360 = 360
        val h360 = (w360.toFloat() * bmp.height / bmp.width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bmp, w360, h360, true)
        FileOutputStream(File(dir, "refs/$captureId.jpg")).use {
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, it)
        }
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()

        val pageName = cleanName(lastClick).ifBlank { "页面" + captureId.takeLast(4) }
        val keywords = JSONArray().apply {
            put(pageName)
            var k = 0
            for (i in 0 until features.length()) {
                val t = features.getJSONObject(i).optString("text")
                if (t.isNotBlank() && t != pageName) {
                    put(t)
                    k++
                    if (k >= 4) break
                }
            }
        }
        val page = JSONObject().apply {
            put("id", captureId)
            put("name", pageName)
            put("refImage", "refs/$captureId.jpg")
            put("pkg", appPackage)
            put("ocrKeywords", keywords)
            put("features", features)
            put("operations", JSONArray())
        }

        var edgeAdded = false
        if (lastClick.isNotBlank() && prevCaptureId.isNotBlank()) {
            val prevFile = File(dir, "pages/$prevCaptureId.json")
            if (prevFile.exists()) {
                val prevPage = runCatching { JSONObject(prevFile.readText()) }.getOrNull()
                if (prevPage != null && prevPage.optString("pkg") == appPackage) {
                    val ops = prevPage.optJSONArray("operations") ?: JSONArray()
                    var exists = false
                    for (i in 0 until ops.length()) {
                        if (ops.optJSONObject(i)?.optString("goTo") == captureId) {
                            exists = true
                            break
                        }
                    }
                    if (!exists) {
                        ops.put(JSONObject().apply {
                            put("name", cleanName(lastClick))
                            put("action", JSONObject().apply {
                                put("type", "tap")
                                put("text", lastClick)
                            })
                            put("goTo", captureId)
                        })
                        prevPage.put("operations", ops)
                        prevFile.writeText(prevPage.toString(2))
                        edgeAdded = true
                        val gf = File(dir, "graph.json")
                        val graph = if (gf.exists())
                            runCatching { JSONObject(gf.readText()) }.getOrDefault(JSONObject())
                        else JSONObject()
                        val nodes = graph.optJSONArray("nodes") ?: JSONArray()
                        val edges = graph.optJSONArray("edges") ?: JSONArray()
                        fun hasNode(id: String): Boolean {
                            for (j in 0 until nodes.length()) if (nodes.optString(j) == id) return true
                            return false
                        }
                        if (!hasNode(prevCaptureId)) nodes.put(prevCaptureId)
                        if (!hasNode(captureId)) nodes.put(captureId)
                        edges.put(JSONObject().apply {
                            put("from", prevCaptureId)
                            put("action", JSONObject().apply {
                                put("type", "tap")
                                put("text", lastClick)
                            })
                            put("to", captureId)
                        })
                        graph.put("nodes", nodes)
                        graph.put("edges", edges)
                        gf.writeText(graph.toString(2))
                    }
                }
            }
        }

        File(dir, "pages/$captureId.json").writeText(page.toString(2))

        val mf = File(dir, "manifest.json")
        val meta = if (mf.exists()) runCatching { JSONObject(mf.readText()) }.getOrDefault(JSONObject()) else JSONObject()
        if (!meta.has("id")) meta.put("id", pkgId)
        if (!meta.has("name")) meta.put("name", "自动包体·" + pkgId.removePrefix("auto_"))
        if (meta.optString("appPackage").isBlank()) meta.put("appPackage", appPackage)
        if (!meta.has("format")) meta.put("format", 1)
        val targets = meta.optJSONArray("targets") ?: JSONArray()
        targets.put(JSONObject().apply {
            put("keywords", JSONArray().apply {
                put(pageName)
            })
            put("page", captureId)
        })
        meta.put("targets", targets)
        mf.writeText(meta.toString(2))

        IngestResult(captureId, pageName, edgeAdded)
    }.getOrNull()

    private fun cleanName(raw: String): String {
        var s = raw.trim()
        for (suffix in listOf("，按钮", ",按钮", "，标签", ",标签", "，标签", "按钮", "标签")) {
            s = s.removeSuffix(suffix)
        }
        return s.take(20)
    }
}