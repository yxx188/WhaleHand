package com.whale.hand.devtools

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.AutoCapture
import com.whale.hand.service.AgentAccessibilityService

class AutoCaptureActivity : AppCompatActivity() {

    private lateinit var statusTv: android.widget.TextView
    private lateinit var btn: android.widget.Button
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "自动抓取")
        DevUi.text(
            this, root,
            "开启后正常操作手机：每次页面切换自动截图+保存控件树，并记录你点了什么。用于自动生成导航包体。\n\n注意：过程中不要手动关无障碍服务。",
            12f
        )
        statusTv = android.widget.TextView(this).apply {
            textSize = 15f
            setPadding(0, DevUi.dp(this@AutoCaptureActivity, 12), 0, DevUi.dp(this@AutoCaptureActivity, 12))
        }
        root.addView(statusTv)
        btn = DevUi.button(this, root, "开始自动抓取") { toggle() }
        DevUi.button(this, root, "清空本次状态") {
            AutoCapture.stop()
            toast("已停止")
            render()
        }
        render()
        handler.postDelayed(object : Runnable {
            override fun run() {
                render()
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun toggle() {
        if (AutoCapture.running) {
            AutoCapture.stop()
            toast("已停止自动抓取")
        } else {
            val svc = AgentAccessibilityService.instance
            if (svc == null) {
                toast("无障碍服务未开启")
                return
            }
            AutoCapture.start(svc)
            toast("已开始：正常操作手机即可")
        }
        render()
    }

    private fun render() {
        val running = AutoCapture.running
        statusTv.text = if (running) {
            "运行中 · 已抓 " + AutoCapture.capturedCount + " 页\n页面切换自动存档 + 自动入包体（debounce 1 秒）" +
                if (AutoCapture.lastIngestInfo.isNotBlank()) "\n最近：" + AutoCapture.lastIngestInfo else ""
        } else {
            "未运行"
        }
        btn.text = if (running) "停止自动抓取" else "开始自动抓取"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}