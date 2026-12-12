package com.whale.hand.devtools

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.TaskLogStore

class LogViewerActivity : AppCompatActivity() {

    private lateinit var body: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var tailMode = false
    private val ticker = object : Runnable {
        override fun run() {
            if (tailMode) showLog(TaskLogStore.current())
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "任务日志")
        DevUi.text(this, root, "应用内查看任务日志；也可以 adb pull 外部镜像目录。", 12f)
        DevUi.button(this, root, "看最新（2 秒刷新）") {
            tailMode = !tailMode
            if (tailMode) showLog(TaskLogStore.current()) else renderList()
        }
        DevUi.button(this, root, "返回列表") {
            tailMode = false
            renderList()
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
        renderList()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun renderList() {
        body.removeAllViews()
        val list = runCatching { TaskLogStore.list(this) }.getOrDefault(emptyList())
        if (list.isEmpty()) {
            DevUi.text(this, body, "还没有任务日志。", 13f)
            return
        }
        for (log in list.take(30)) {
            DevUi.row(this, body, TaskLogStore.label(log), "点击查看全文") {
                tailMode = false
                showLog(log.id)
            }
        }
    }

    private fun showLog(id: String) {
        if (id.isBlank()) {
            body.removeAllViews()
            DevUi.text(this, body, "当前没有正在写的任务日志。", 13f)
            return
        }
        val text = runCatching { TaskLogStore.read(this, id) }.getOrDefault("")
        body.removeAllViews()
        DevUi.text(this, body, "日志：" + id + "（" + text.length + " 字）", 12f)
        DevUi.text(this, body, text.lines().take(800).joinToString("\n"), 11f)
    }
}