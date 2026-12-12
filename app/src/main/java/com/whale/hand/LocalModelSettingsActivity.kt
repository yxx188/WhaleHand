package com.whale.hand

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.LocalLlm
import com.whale.hand.databinding.ActivityLocalModelSettingsBinding
import kotlin.concurrent.thread

class LocalModelSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLocalModelSettingsBinding

    private val pickModel = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLocalModelSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnImport.setOnClickListener { v -> haptic(v); pickModel.launch("*/*") }
        binding.btnDownload.setOnClickListener { v -> haptic(v); downloadModel() }
        binding.btnModeAuto.setOnClickListener { v -> haptic(v); setDecideMode(0) }
        binding.btnModeLocal.setOnClickListener { v -> haptic(v); setDecideMode(1) }
        binding.btnModeApi.setOnClickListener { v -> haptic(v); setDecideMode(2) }
        binding.btnLoad.setOnClickListener { v -> haptic(v); doLoad() }
        binding.btnDeleteModel.setOnClickListener { v -> haptic(v); deleteModel() }
        binding.btnTest.setOnClickListener { v -> haptic(v); doTest() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun setDecideMode(mode: Int) {
        com.whale.hand.agent.AgentConfig.decideMode = mode
        toast("决策模式已切换：" + modeText(mode))
        refresh()
    }

    private fun modeText(mode: Int): String = when (mode) {
        0 -> "自动（本地优先 → 小模型 → 大模型）"
        1 -> "仅本地（本地失败直接大模型）"
        2 -> "仅 API（小模型 → 大模型）"
        else -> "只用大模型"
    }

    private fun refresh() {
        binding.tvDecideMode.text = "当前：" + modeText(com.whale.hand.agent.AgentConfig.decideMode)
        val imported = LocalLlm.isImported(this)
        binding.tvModelStatus.text = if (imported) {
            "模型：已导入（" + LocalLlm.modelSizeMb(this) + " MB）"
        } else {
            "模型：未导入（需要 Gemma 2B .task 文件）"
        }
        binding.tvEngineStatus.text = "引擎：" + LocalLlm.state
    }

    private fun importModel(uri: Uri) {
        val target = LocalLlm.modelFile(this)
        target.parentFile?.mkdirs()
        toast("复制模型中，1.5GB 需要一点时间…")
        thread(name = "local-model-import") {
            val err = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { out -> input.copyTo(out, 1 shl 20) }
                } ?: throw IllegalStateException("打不开文件")
            }.exceptionOrNull()
            runOnUiThread {
                if (err == null) {
                    toast("模型已导入：" + LocalLlm.modelSizeMb(this) + " MB")
                    refresh()
                } else {
                    toast("导入失败：" + (err.message ?: "未知"))
                }
            }
        }
    }

    private fun deleteModel() {
        LocalLlm.unload()
        val f = LocalLlm.modelFile(this)
        if (!f.exists()) {
            toast("没有模型文件")
            return
        }
        val ok = f.delete()
        toast(if (ok) "模型已删除，可以下载新的" else "删除失败")
        binding.tvTestResult.text = ""
        binding.tvDownloadProgress.text = ""
        refresh()
    }

    private fun downloadModel() {
        if (LocalLlm.isImported(this)) {
            toast("已有模型文件，先删掉再下载（或直接加载）")
            return
        }
        val target = LocalLlm.modelFile(this)
        target.parentFile?.mkdirs()
        toast("开始下载 1.9GB，请保持网络…")
        binding.tvDownloadProgress.text = "准备下载…"
        thread(name = "local-model-download") {
            val err = runCatching {
                val conn = java.net.URL(LocalLlm.MODEL_URL).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 120000
                conn.instanceFollowRedirects = true
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    java.io.FileOutputStream(target).use { out ->
                        val buf = ByteArray(1024 * 1024)
                        var read = 0L
                        var lastUi = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (read - lastUi >= 32L * 1024 * 1024) {
                                lastUi = read
                                val pct = if (total > 0) read * 100 / total else 0
                                runOnUiThread {
                                    binding.tvDownloadProgress.text =
                                        "下载中 " + pct + "% · " + (read / 1024 / 1024) + " MB" +
                                            (if (total > 0) (" / " + (total / 1024 / 1024) + " MB") else "")
                                }
                            }
                        }
                    }
                }
            }.exceptionOrNull()
            runOnUiThread {
                if (err == null) {
                    binding.tvDownloadProgress.text = "下载完成：" + LocalLlm.modelSizeMb(this) + " MB"
                    toast("模型下载完成，可以加载了")
                    refresh()
                } else {
                    binding.tvDownloadProgress.text = "下载失败：" + (err.message ?: "未知")
                    toast("下载失败：" + (err.message ?: "未知"))
                    runCatching { target.delete() }
                }
            }
        }
    }

    private fun doLoad() {
        if (!LocalLlm.isImported(this)) {
            toast("先导入模型文件")
            return
        }
        toast("加载中（首次约 10-30 秒）…")
        thread(name = "local-model-load") {
            val ok = LocalLlm.loadBlocking(this)
            runOnUiThread {
                toast(if (ok) "模型已加载" else "加载失败：" + LocalLlm.state)
                refresh()
            }
        }
    }

    private fun doTest() {
        binding.tvTestResult.text = "推理中…"
        thread(name = "local-model-test") {
            val tLoad = System.currentTimeMillis()
            val ok = LocalLlm.loadBlocking(this)
            val loadMs = System.currentTimeMillis() - tLoad
            if (!ok) {
                runOnUiThread {
                    binding.tvTestResult.text = "模型未就绪：" + LocalLlm.state
                    refresh()
                }
                return@thread
            }
            val prompt = "用一句话回答：1+1 等于几？"
            val inTok = LocalLlm.countTokens(prompt)
            val start = System.currentTimeMillis()
            runOnUiThread { binding.tvTestResult.text = "推理中（同步，约几秒到几十秒）…" }
            val out = LocalLlm.generateBlocking(prompt)
            val cost = System.currentTimeMillis() - start
            val text = out ?: ""
            val outTok = if (text.isNotBlank()) LocalLlm.countTokens(text) else 0
            val tps = if (cost > 0) outTok * 1000.0 / cost else 0.0
            runOnUiThread {
                binding.tvTestResult.text = if (text.isBlank()) {
                    "测试失败：" + LocalLlm.state +
                        "\n加载：" + loadMs + " ms\n耗时：" + cost + " ms"
                } else {
                    "输出：\n" + text + "\n\n" +
                        "加载：" + loadMs + " ms\n" +
                        "输入：" + inTok + " token · 输出：" + outTok + " token\n" +
                        "耗时：" + cost + " ms · 速度：" + String.format("%.1f", tps) + " tok/s"
                }
                refresh()
            }
        }
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}