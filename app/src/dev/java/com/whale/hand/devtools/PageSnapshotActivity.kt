package com.whale.hand.devtools

import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.OcrHelper
import com.whale.hand.agent.PageMatcher
import com.whale.hand.service.AgentAccessibilityService
import kotlin.concurrent.thread

class PageSnapshotActivity : AppCompatActivity() {

    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "页面快照检查")
        DevUi.text(this, root, "抓当前屏幕：dump树 / OCR / dHash / 截图 / 包体匹配。只用于调试，不落盘。", 12f)
        DevUi.button(this, root, "抓取当前屏幕") { capture() }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
    }

    private fun capture() {
        body.removeAllViews()
        val svc = AgentAccessibilityService.instance
        if (svc == null) {
            DevUi.text(this, body, "无障碍服务未开启，抓不到屏幕。", 13f)
            return
        }
        DevUi.text(this, body, "抓取中…（截图 + OCR 约 1-2 秒）", 13f)

        thread(name = "dev-snapshot") {
            val tree = runCatching { svc.dumpTree() }.getOrDefault("")
            val jpeg = runCatching { svc.screenshotJpeg(85) }.getOrNull()
            var ocr = ""
            if (jpeg != null) {
                ocr = runCatching {
                    OcrHelper.recognizeJpeg(jpeg)?.let { OcrHelper.flatten(it.text) }
                }.getOrNull().orEmpty()
            }
            val match = if (jpeg != null) {
                runCatching { PageMatcher.match(this, svc.lastPackage, jpeg, ocr, tree) }.getOrNull()
            } else null
            var hash = ""
            if (jpeg != null) {
                hash = runCatching {
                    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    if (bmp == null) "" else {
                        val h = PageMatcher.dHash(bmp)
                        bmp.recycle()
                        String.format("%016x", h)
                    }
                }.getOrDefault("")
            }
            runOnUiThread { render(svc, tree, jpeg, ocr, match, hash) }
        }
    }

    private fun render(
        svc: AgentAccessibilityService,
        tree: String,
        jpeg: ByteArray?,
        ocr: String,
        match: PageMatcher.Match?,
        hash: String
    ) {
        body.removeAllViews()

        DevUi.text(this, body, buildString {
            appendLine("包名：" + svc.lastPackage)
            appendLine("窗口数：" + svc.windowCount() + " · 文字节点：" + svc.lastTextNodeCount +
                " · dumpOk=" + svc.lastDumpOk)
            appendLine("截图：" + (if (jpeg == null) "失败（" + svc.lastScreenshotError + "）" else (jpeg.size / 1024).toString() + " KB"))
            appendLine("dHash：" + (hash.ifBlank { "—" }))
            appendLine("OCR：" + (if (ocr.isBlank()) "无" else ocr.length.toString() + " 字"))
        }, 12f)

        if (jpeg != null) {
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            if (bmp != null) {
                val img = ImageView(this)
                img.setImageBitmap(bmp)
                val w = DevUi.dp(this, 180)
                val h = (w.toFloat() * bmp.height / bmp.width).toInt().coerceAtMost(DevUi.dp(this, 420))
                body.addView(img, LinearLayout.LayoutParams(w, h))
            }
        }

        DevUi.section(this, body, "包体匹配")
        DevUi.text(this, body, if (match == null) {
            "没匹配到（当前 App 没有包体，或 dHash 距离超阈值）"
        } else buildString {
            appendLine("包体：" + match.pkg.name + "（" + match.pkg.id + "）")
            appendLine("页面：" + match.page.name + "（" + match.page.id + "）")
            appendLine("距离：" + match.distance + " · 强匹配：" + match.strong)
            appendLine("关键词命中：" + match.keywordHits + " · 特征命中：" + match.featureHits)
        }, 12f)

        DevUi.section(this, body, "OCR 文本")
        DevUi.text(this, body, ocr.ifBlank { "（空）" }, 12f)

        DevUi.section(this, body, "dump 树（前 60 行）")
        DevUi.text(this, body, tree.lines().take(60).joinToString("\n").ifBlank { "（空）" }, 11f)
    }
}