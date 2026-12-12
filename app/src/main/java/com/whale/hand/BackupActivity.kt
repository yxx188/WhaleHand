package com.whale.hand

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.whale.hand.agent.BackupBundle
import com.whale.hand.databinding.ActivityBackupBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class BackupActivity : AppCompatActivity() {

    private companion object {
        private const val STATE_PASSWORD = "pending_password"
        private const val STATE_SANITIZE = "pending_sanitize"
    }

    private lateinit var binding: ActivityBackupBinding
    private var pendingPassword: String = ""
    private var pendingSanitize: Boolean = false
    private var busy: Boolean = false

    private val createDoc =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri == null) return@registerForActivityResult
            doExport(uri, pendingPassword, pendingSanitize)
        }

    private val openDoc =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            askImportPassword(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPassword = savedInstanceState?.getString(STATE_PASSWORD).orEmpty()
        pendingSanitize = savedInstanceState?.getBoolean(STATE_SANITIZE, false) ?: false
        binding = ActivityBackupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnExport.setOnClickListener { v -> haptic(v); askExportPassword() }
        binding.btnExportMasked.setOnClickListener { v -> haptic(v); startMaskedExport() }
        binding.btnImport.setOnClickListener { v -> haptic(v); startImport() }
        refreshSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PASSWORD, pendingPassword)
        outState.putBoolean(STATE_SANITIZE, pendingSanitize)
    }

    override fun onResume() {
        super.onResume()
        refreshSummary()
    }

    private fun refreshSummary() {
        thread(name = "whbak-summary") {
            val s = runCatching { BackupBundle.summary(this) }.getOrNull() ?: return@thread
            runOnUiThread { binding.tvStatus.text = "当前数据：" + s.text() }
        }
    }

    private fun askExportPassword() {
        if (busy) return
        val input = EditText(this).apply {
            hint = "留空 = 不设密码（明文 zip，含 Key）"
            setSingleLine(true)
        }
        val wrap = padWrap(input)
        MaterialAlertDialogBuilder(this)
            .setTitle("导出整包")
            .setMessage("含 API Key、聊天、记忆、模型档案。\n设了密码就是标准 AES-256 加密 zip（电脑 7-Zip 可打开）；留空则是不加密的明文 zip。")
            .setView(wrap)
            .setPositiveButton("导出") { _, _ ->
                pendingPassword = input.text.toString()
                pendingSanitize = false
                createDoc.launch(BackupBundle.defaultFileName(this))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun startMaskedExport() {
        if (busy) return
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
        pendingPassword = ""
        pendingSanitize = true
        createDoc.launch("WhaleHand_v" + BuildConfig.VERSION_NAME + "_masked_" + stamp + ".whbak")
    }

    private fun doExport(uri: Uri, password: String, sanitize: Boolean) {
        if (busy) return
        setBusy(true)
        thread(name = "whbak-export") {
            val r = runCatching { BackupBundle.export(this, uri, password, sanitize) }
                .getOrElse { BackupBundle.ExportResult(false, "导出失败：" + (it.message ?: "未知错误")) }
            runOnUiThread {
                setBusy(false)
                if (r.ok) {
                    if (r.hasPlaintextKey) {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("导出完成（未加密且含 Key）")
                            .setMessage(r.message + "。这份明文 zip 里含 API Key，别丢云盘、别外传。")
                            .setPositiveButton("知道了", null)
                            .show()
                    } else {
                        toast(r.message)
                    }
                } else {
                    showError(r.message)
                }
            }
        }
    }

    private fun startImport() {
        if (busy) return
        openDoc.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
    }

    private fun askImportPassword(uri: Uri) {
        val input = EditText(this).apply {
            hint = "设了密码就输入；没设密码留空"
            setSingleLine(true)
        }
        val wrap = padWrap(input)
        MaterialAlertDialogBuilder(this)
            .setTitle("导入整包")
            .setMessage("会用包里的数据覆盖当前 App 的数据（导入前自动备份当前版本）。导完需要重启 App 生效。")
            .setView(wrap)
            .setPositiveButton("导入") { _, _ -> doImport(uri, input.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doImport(uri: Uri, password: String) {
        if (busy) return
        setBusy(true)
        thread(name = "whbak-import") {
            val r = runCatching { BackupBundle.import(this, uri, password) }
                .getOrElse { BackupBundle.ImportResult(false, "导入失败：" + (it.message ?: "未知错误")) }
            runOnUiThread {
                setBusy(false)
                if (r.ok) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("导入完成")
                        .setMessage(r.message + "\n\n重启 App 后生效。")
                        .setPositiveButton("立即重启") { _, _ -> restartApp() }
                        .setNegativeButton("稍后", null)
                        .show()
                } else {
                    showError(r.message)
                }
            }
        }
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(intent)
        }
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun padWrap(input: EditText): LinearLayout {
        val d = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
            addView(input)
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.btnExport.isEnabled = !value
        binding.btnExportMasked.isEnabled = !value
        binding.btnImport.isEnabled = !value
        if (value) binding.tvStatus.text = "处理中…（数据大时要几十秒）"
    }

    private fun showError(msg: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("出错了")
            .setMessage(msg)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
