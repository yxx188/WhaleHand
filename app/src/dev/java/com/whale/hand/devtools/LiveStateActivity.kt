package com.whale.hand.devtools

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.DebugMirror
import com.whale.hand.agent.MapTracker
import com.whale.hand.agent.TokenTracker
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LiveStateActivity : AppCompatActivity() {

    private lateinit var body: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "实时状态")
        DevUi.text(this, root, "读 agent_state.json（任务运行中每步覆盖）+ 内存统计。2 秒自动刷新。", 12f)
        DevUi.button(this, root, "立即刷新") { refresh() }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun refresh() {
        body.removeAllViews()

        DevUi.section(this, body, "内存统计（本进程）")
        DevUi.text(this, body, "token：" + TokenTracker.summary(), 12f)
        DevUi.text(this, body, "包体：" + MapTracker.summary(), 12f)

        DevUi.section(this, body, "agent_state.json")
        val f = File(DebugMirror.dir(this), "agent_state.json")
        if (!f.exists()) {
            DevUi.text(this, body, "还没有状态文件（还没跑过任务，或 2.8.3 之前的版本）。", 12f)
            return
        }
        val text = runCatching { JSONObject(f.readText()) }.getOrNull()
        if (text == null) {
            DevUi.text(this, body, "解析失败：" + f.absolutePath, 12f)
            return
        }
        val ts = text.optLong("updatedAt", 0L)
        val time = if (ts > 0) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts)) else "—"
        DevUi.text(this, body, buildString {
            appendLine("更新于：" + time + "（每 2 秒刷新）")
            appendLine("running：" + text.optBoolean("running", false) + " · paused：" + text.optBoolean("paused", false))
            appendLine("step：" + text.optInt("step", 0))
            appendLine("goal：" + text.optString("goal"))
            appendLine("plan：" + text.optString("plan"))
            appendLine("memory：" + text.optString("memory"))
            appendLine("lastAction：" + text.optString("lastAction"))
            appendLine("lastResult：" + text.optString("lastResult"))
            appendLine("tokens：" + text.optString("tokens"))
        }, 12f)

        val recent = text.optJSONArray("recent")
        if (recent != null && recent.length() > 0) {
            DevUi.section(this, body, "最近动作")
            val sb = StringBuilder()
            for (i in 0 until recent.length()) sb.appendLine("- " + recent.optString(i))
            DevUi.text(this, body, sb.toString(), 12f)
        }

        DevUi.section(this, body, "文件路径")
        DevUi.text(this, body, f.absolutePath, 11f)
    }
}