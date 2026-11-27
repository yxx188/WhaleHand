package com.whale.hand.devtools

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.BuildConfig
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.FeatureFlags
import com.whale.hand.agent.MemoryStore
import com.whale.hand.agent.ModelStore
import com.whale.hand.agent.SkillStore
import com.whale.hand.agent.ExperienceStore
import com.whale.hand.chat.ChatStore
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DataOverviewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "数据总览")
        DevUi.text(this, root, infoText(), 12f)
        DevUi.section(this, root, "数据文件")
        DevUi.text(this, root, filesText(), 12f)
        DevUi.section(this, root, "模型 / 设置")
        DevUi.text(this, root, settingsText(), 12f)
    }

    private fun infoText(): String {
        val b = StringBuilder()
        b.append("包名：").append(packageName).append('\n')
        b.append("版本：").append(BuildConfig.VERSION_NAME).append("（code ").append(BuildConfig.VERSION_CODE).append("）\n")
        b.append("渠道：").append(if (BuildConfig.DEV_CHANNEL) "开发版" else "使用版").append('\n')
        b.append("设备：").append(android.os.Build.BRAND).append(' ').append(android.os.Build.MODEL)
            .append(" / Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
        b.append("数据目录：").append(filesDir.absolutePath)
        return b.toString()
    }

    private fun filesText(): String {
        val fd = filesDir
        val b = StringBuilder()
        b.append("长期记忆 memory.jsonl：").append(lineCount(File(fd, "memory.jsonl"))).append(" 条 / ")
            .append(sizeOf(File(fd, "memory.jsonl"))).append("\n")
        b.append("案例 cases.json：").append(arrayLen(File(fd, "cases.json"))).append(" 张 / ")
            .append(sizeOf(File(fd, "cases.json"))).append("\n")
        b.append("技能 skills.json：").append(arrayLen(File(fd, "skills.json"))).append(" 条 / ")
            .append(sizeOf(File(fd, "skills.json"))).append("\n")
        b.append("分类 categories.json：").append(arrayLen(File(fd, "categories.json"))).append(" 个 / ")
            .append(sizeOf(File(fd, "categories.json"))).append("\n")
        b.append("聊天会话：").append(runCatching { ChatStore.sessions(this).size }.getOrDefault(0)).append(" 个 / ")
            .append(sizeOf(File(fd, "chats"))).append("\n")
        b.append("过程记录：").append(dirCount(File(fd, "episodes"))).append(" 个文件 / ")
            .append(sizeOf(File(fd, "episodes"))).append("\n")
        b.append("任务日志：").append(dirCount(File(fd, "tasklogs"))).append(" 个文件 / ")
            .append(sizeOf(File(fd, "tasklogs"))).append("\n")
        b.append("自动备份：").append(dirCount(File(fd, "whbak_auto"))).append(" 份 / ")
            .append(sizeOf(File(fd, "whbak_auto"))).append("\n")
        b.append("数据总计：").append(sizeOf(fd))
        return b.toString()
    }

    private fun settingsText(): String {
        val b = StringBuilder()
        b.append("模型档案：").append(runCatching { ModelStore.profiles().size }.getOrDefault(0)).append(" 个，当前：")
            .append(runCatching { ModelStore.current()?.model }.getOrNull() ?: AgentConfig.model).append('\n')
        b.append("记忆注入：任务 ").append(AgentConfig.memoryTaskLimit).append(" 条 / 聊天 ")
            .append(AgentConfig.memoryChatLimit).append(" 条 · 等级标签 ")
            .append(if (AgentConfig.memoryShowLevel) "开" else "关").append('\n')
        b.append("自定义提示词：").append(AgentConfig.chatPrompt.length).append(" 字\n")
        b.append("过程记录保留：").append(AgentConfig.episodeKeepDays).append(" 天\n")
        b.append("实验开关：\n")
        for (f in FeatureFlags.ALL) {
            b.append("- ").append(f.title).append("：").append(if (FeatureFlags.isOn(f.key)) "开" else "关").append('\n')
        }
        b.append("最后刷新：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
        return b.toString()
    }

    private fun lineCount(f: File): Int {
        if (!f.isFile) return 0
        var n = 0
        f.bufferedReader().use { r -> while (r.readLine() != null) n++ }
        return n
    }

    private fun arrayLen(f: File): Int {
        if (!f.isFile) return 0
        return runCatching { JSONArray(f.readText(Charsets.UTF_8)).length() }.getOrDefault(0)
    }

    private fun dirCount(d: File): Int = if (d.isDirectory) (d.listFiles()?.count { it.isFile } ?: 0) else 0

    private fun sizeOf(f: File): String {
        if (!f.exists()) return "0 B"
        var total = 0L
        if (f.isFile) total = f.length() else f.walkTopDown().forEach { if (it.isFile) total += it.length() }
        val kb = total / 1024.0
        return if (kb < 1024) String.format(Locale.US, "%.1f KB", kb) else String.format(Locale.US, "%.2f MB", kb / 1024)
    }
}
