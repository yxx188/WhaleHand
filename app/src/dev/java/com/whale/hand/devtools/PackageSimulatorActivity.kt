package com.whale.hand.devtools

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class PackageSimulatorActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.allowFileAccess = true
        webView.addJavascriptInterface(Bridge(), "AndroidBridge")
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = android.webkit.WebChromeClient()
        val html = runCatching { buildHtml() }.getOrElse {
            Toast.makeText(this, "加载失败：" + it.message, Toast.LENGTH_LONG).show()
            "<html><body style='background:#111;color:#eee'>加载失败</body></html>"
        }
        webView.loadDataWithBaseURL("file:///", html, "text/html", "utf-8", null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun saveEdges(json: String) {
            runOnUiThread {
                runCatching {
                    val dir = File(filesDir, "simulator").apply { mkdirs() }
                    File(dir, "edges.json").writeText(json)
                    Toast.makeText(this@PackageSimulatorActivity, "已保存 edges.json", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this@PackageSimulatorActivity, "保存失败：" + it.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun buildHtml(): String {
        val template = assets.open("simulator.html").bufferedReader().readText()
        var w = 1260; var h = 2800
        val pages = JSONArray()
        val base = getExternalFilesDir("package_capture")
        if (base != null && base.exists()) {
            val dirs = base.listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: emptyList()
            for (dir in dirs) {
                val dumpFile = File(dir, "dump.txt")
                val imgFile = File(dir, "screenshot.jpg")
                if (!dumpFile.exists() || !imgFile.exists()) continue
                val meta = runCatching { JSONObject(File(dir, "meta.json").readText()) }
                    .getOrDefault(JSONObject())
                val pageId = dir.name
                val pageName = meta.optString("pageName").ifBlank { pageId }
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(imgFile.absolutePath, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    w = opts.outWidth
                    h = opts.outHeight
                }
                val nodes = parseDump(dumpFile.readText())
                val imgB64 = Base64.encodeToString(imgFile.readBytes(), Base64.NO_WRAP)
                pages.put(JSONObject().apply {
                    put("id", pageId)
                    put("name", pageName)
                    put("img", "data:image/jpeg;base64," + imgB64)
                    put("width", w)
                    put("height", h)
                    put("nodes", nodes)
                })
            }
        }
        val data = JSONObject().apply {
            put("pages", pages)
            put("edges", JSONArray())
        }.toString()
        return template.replace("__DATA__", data)
    }

    private fun parseDump(dump: String): JSONArray {
        val nodes = JSONArray()
        val rx = Regex("""#(\d+) \[(TAP|TEXT|INPUT)\]\s*(\S*) d(\d+) text="([^"]*)" center=\((\d+),(\d+)\) size=(\d+)x(\d+)""")
        for (line in dump.lines()) {
            val m = rx.find(line) ?: continue
            val g = m.groupValues
            nodes.put(JSONObject().apply {
                put("id", g[1])
                put("kind", g[2])
                put("text", g[5])
                put("cx", g[6].toInt())
                put("cy", g[7].toInt())
                put("w", g[8].toInt())
                put("h", g[9].toInt())
            })
        }
        return nodes
    }
}