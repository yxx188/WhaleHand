package com.whale.hand.devtools

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.MemoryStore

/** 看真实注入内容：任务 / 聊天两个口径，条数可临时改（只影响预览）。 */
class PromptPreviewActivity : AppCompatActivity() {

    private lateinit var etPkg: EditText
    private lateinit var etTaskLimit: EditText
    private lateinit var etChatLimit: EditText
    private lateinit var tvTask: TextView
    private lateinit var tvChat: TextView
    private lateinit var tvMeta: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "Prompt 注入预览")
        DevUi.text(this, root, "口径与真实注入一致：任务注入 = 通用 + 当前应用；聊天注入 = 通用 + 已验证应用。这里改条数只影响预览，不改设置。", 12f)

        DevUi.section(this, root, "任务注入")
        etPkg = EditText(this).apply {
            hint = "应用包名（留空只注入通用记忆）"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(etPkg)
        etTaskLimit = EditText(this).apply {
            hint = "任务注入条数"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(AgentConfig.memoryTaskLimit.toString())
        }
        root.addView(etTaskLimit)
        tvTask = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
        }
        root.addView(tvTask)

        DevUi.section(this, root, "聊天注入")
        etChatLimit = EditText(this).apply {
            hint = "聊天注入条数"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(AgentConfig.memoryChatLimit.toString())
        }
        root.addView(etChatLimit)
        tvChat = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
        }
        root.addView(tvChat)

        tvMeta = TextView(this).apply { textSize = 12f }
        root.addView(tvMeta)

        DevUi.button(this, root, "刷新预览") { refresh() }
        refresh()
    }

    private fun refresh() {
        val pkg = etPkg.text.toString().trim()
        val taskLimit = etTaskLimit.text.toString().toIntOrNull() ?: AgentConfig.memoryTaskLimit
        val chatLimit = etChatLimit.text.toString().toIntOrNull() ?: AgentConfig.memoryChatLimit
        val showTags = AgentConfig.memoryShowLevel

        val task = runCatching { MemoryStore.promptBlock(this, pkg, taskLimit, showTags) }.getOrDefault("")
        val chat = runCatching { MemoryStore.chatPromptBlock(this, chatLimit, showTags) }.getOrDefault("")

        tvTask.text = if (task.isBlank()) "（没有可注入的记忆）" else task
        tvChat.text = if (chat.isBlank()) "（没有可注入的记忆）" else chat
        tvMeta.text = "估算 token：任务 " + estimate(task) + " / 聊天 " + estimate(chat) +
            "（按汉字≈0.75 token 粗估，仅供对比）"
    }

    private fun estimate(s: String): Int = (s.length * 0.75).toInt()
}
