package com.whale.hand

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.AppRules
import com.whale.hand.agent.ConfigStore
import com.whale.hand.agent.ExperienceStore
import com.whale.hand.agent.MemoryStore
import com.whale.hand.agent.SkillStore
import com.whale.hand.agent.ToolBridge
import com.whale.hand.chat.ChatStore
import com.whale.hand.databinding.ActivityDataSettingsBinding
import com.whale.hand.service.OverlayManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 数据与工具：长期记忆编辑 / 记忆导入导出 / 配置导入导出 / 一键配置 /
 * Termux 命令权限 / 清空聊天记录。
 * 逻辑全部从 2.0 的 SettingsActivity 原样搬过来。
 */
class DataSettingsActivity : AppCompatActivity() {

    companion object {
        private const val REQ_TERMUX = 1001
    }

    private lateinit var binding: ActivityDataSettingsBinding

    private val exportConfigLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            val ok = runCatching {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(ConfigStore.exportJson(true).toByteArray(Charsets.UTF_8))
                } ?: error("no stream")
            }.isSuccess
            toast(if (ok) "已导出完整配置（含 Key，注意保管）" else "导出失败")
        }

    private val exportConfigMaskedLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            val ok = runCatching {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(ConfigStore.exportJson(false).toByteArray(Charsets.UTF_8))
                } ?: error("no stream")
            }.isSuccess
            toast(if (ok) "已导出脱敏配置（不含 Key）" else "导出失败")
        }

    private val importConfigLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val text = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                toast("读取文件失败")
                return@registerForActivityResult
            }
            val n = runCatching { ConfigStore.importJson(text) }.getOrDefault(0)
            if (n <= 0) {
                toast("这份文件里没有认识的配置字段")
            } else {
                OverlayManager.setBarEnabled(AgentConfig.floatingInput)
                toast("已导入 " + n + " 项配置")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDataSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ConfigStore.refreshFlag(this)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnMemory.setOnClickListener { v ->
            haptic(v)
            startActivity(Intent(this, MemoryCenterActivity::class.java))
        }
        binding.btnConfigIO.setOnClickListener { v -> haptic(v); showConfigDialog() }
        binding.btnOneTap.setOnClickListener { v -> haptic(v); confirmOneTap() }
        binding.btnPerm.setOnClickListener { v ->
            haptic(v)
            if (ToolBridge.hasPermission(this)) {
                toast("已经有 Termux 命令权限了")
            } else {
                requestPermissions(arrayOf(ToolBridge.PERM_RUN_COMMAND), REQ_TERMUX)
            }
        }
        binding.btnBundleIO.setOnClickListener { v ->
            haptic(v)
            startActivity(Intent(this, BackupActivity::class.java))
        }
        binding.btnClearChat.setOnClickListener { v -> haptic(v); confirmClearChat() }
    }

    override fun onResume() {
        super.onResume()
        refreshMemorySummary()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_TERMUX) {
            val ok = grantResults.isNotEmpty() &&
                grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            toast(if (ok) "已授予，shell 动作可用了" else "没授予，shell 动作会一直失败")
        }
    }

    private fun refreshMemorySummary() {
        val app = applicationContext
        thread(name = "whale-data-summary") {
            val mem = runCatching { MemoryStore.count(app) }.getOrDefault(0)
            val caseCount = runCatching { ExperienceStore.list(app).size }.getOrDefault(0)
            val skillCount = runCatching { SkillStore.list(app).size }.getOrDefault(0)
            runOnUiThread {
                binding.tvMemorySummary.text = "长期记忆 " + mem + " 条 · 案例 " + caseCount + " · 技能 " + skillCount
            }
        }
    }

    // ---------------- 配置导入导出 / 一键配置 ----------------

    private fun confirmOneTap() {
        if (!ConfigStore.canOneTap()) {
            toast("已经有 Key 了，一键配置不再可用")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("一键配置")
            .setMessage(
                "只填地址和模型，Key 还是你自己填：\n\n" +
                    "地址：" + ConfigStore.DS_URL + "\n" +
                    "模型：" + ConfigStore.DS_MODEL + "\n\n" +
                    "视觉外挂默认指向 " + ConfigStore.DS_VISION_MODEL + "。"
            )
            .setPositiveButton("填好") { _, _ ->
                val ok = ConfigStore.applyOneTap(this)
                toast(if (ok) "已填好，去模型页补 API Key" else "一键配置不可用")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showConfigDialog() {
        val items = arrayOf(
            "导出完整配置（含 Key）",
            "导出脱敏配置（不含 Key）",
            "导入配置文件"
        )
        AlertDialog.Builder(this)
            .setTitle("配置")
            .setItems(items) { _, which ->
                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                when (which) {
                    0 -> AlertDialog.Builder(this)
                        .setTitle("注意")
                        .setMessage("完整配置里是明文的 API Key，存哪里、发给谁，自己拿捏。")
                        .setPositiveButton("继续导出") { _, _ ->
                            exportConfigLauncher.launch("whale-config-" + stamp + ".json")
                        }
                        .setNegativeButton("取消", null)
                        .show()

                    1 -> exportConfigMaskedLauncher.launch("whale-config-safe-" + stamp + ".json")

                    else -> importConfigLauncher
                        .launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClearChat() {
        val n = ChatStore.sessions(this).size
        AlertDialog.Builder(this)
            .setTitle("清空聊天记录")
            .setMessage(
                "会删掉全部 " + n + " 个会话和其中的消息。\n" +
                    "长期记忆和过程记录不受影响。删了找不回来。"
            )
            .setPositiveButton("清空") { _, _ ->
                ChatStore.clearAll(this)
                ChatStore.setCurrentSession(this, "")
                toast("聊天记录已清空")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 黑名单 ----------------

    private fun showRulesDialog() {
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val edit = EditText(this).apply {
            setText(AppRules.blocked.joinToString("\n"))
            hint = "一行一个包名"
            gravity = Gravity.TOP
            minLines = 6
        }
        val wrap = ScrollView(this).apply {
            setPadding(pad, pad, pad, 0)
            addView(edit)
        }
        AlertDialog.Builder(this)
            .setTitle("黑名单（这些应用里不执行操作）")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                val pkgs = edit.text.toString().lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toSet()
                AppRules.blocked = pkgs
                toast("已保存 " + pkgs.size + " 个包名")
            }
            .setNeutralButton("恢复默认") { _, _ ->
                AppRules.reset()
                toast("已恢复默认")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}