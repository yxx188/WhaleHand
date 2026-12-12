package com.whale.hand.devtools

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.ToolBridge
import com.whale.hand.service.AgentAccessibilityService
import kotlin.concurrent.thread

class ActionTesterActivity : AppCompatActivity() {

    private lateinit var svc: AgentAccessibilityService
    private lateinit var etInput: EditText
    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val service = AgentAccessibilityService.instance
        if (service == null) {
            val root = DevUi.page(this)
            DevUi.title(this, root, "手动动作测试")
            DevUi.text(this, root, "无障碍服务未开启，无法测试。", 13f)
            return
        }
        svc = service
        val root = DevUi.page(this)
        DevUi.title(this, root, "手动动作测试")
        DevUi.text(this, root, "不经过模型，直接派发动作。输入文字后点按钮。", 12f)

        etInput = EditText(this).apply {
            hint = "文字 / 命令"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(etInput)

        DevUi.section(this, root, "节点")
        DevUi.button(this, root, "找节点（按文字）") { findNode() }
        DevUi.button(this, root, "点文字（按文字点击）") { tapText() }

        DevUi.section(this, root, "手势")
        DevUi.button(this, root, "前滚") { scroll(true) }
        DevUi.button(this, root, "后滚") { scroll(false) }
        DevUi.button(this, root, "返回") { out.text = "back=" + svc.globalBack() }
        DevUi.button(this, root, "回桌面") { out.text = "home=" + svc.globalHome() }

        DevUi.section(this, root, "shell")
        DevUi.button(this, root, "执行命令（ToolBridge）") { runShell() }

        DevUi.section(this, root, "输出")
        out = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
            text = "（等待操作）"
        }
        root.addView(out)
    }

    private fun findNode() {
        val q = etInput.text?.toString()?.trim().orEmpty()
        if (q.isEmpty()) { out.text = "先输入文字"; return }
        val id = svc.findNodeByText(q)
        out.text = if (id == null) "没找到「" + q + "」"
        else "id=" + id + "\ntext=" + svc.nodeText(id) + "\ncenter=" + svc.nodeCenter(id)
    }

    private fun tapText() {
        val q = etInput.text?.toString()?.trim().orEmpty()
        if (q.isEmpty()) { out.text = "先输入文字"; return }
        val id = svc.findNodeByText(q)
        val ok = svc.tapText(q)
        out.text = "tapText(\"" + q + "\") = " + ok + (if (id != null) "\n节点 id=" + id + " text=" + svc.nodeText(id) else "\n（没找到节点，可能按坐标兜底失败）")
    }

    private fun scroll(forward: Boolean) {
        out.text = "scroll(" + forward + ") = " + svc.scrollContainer(forward)
    }

    private fun runShell() {
        val cmd = etInput.text?.toString()?.trim().orEmpty()
        if (cmd.isEmpty()) { out.text = "先输入命令"; return }
        out.text = "执行中…"
        thread(name = "dev-shell") {
            val r = runCatching { ToolBridge.run(applicationContext, cmd) }.getOrElse { "异常：" + it.message }
            runOnUiThread { out.text = r }
        }
    }
}