package com.whale.hand.agent

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File

object LocalLlm {

    private const val MODEL_DIR = "models"
    private const val MODEL_FILE = "local_llm.task"

    const val MODEL_URL =
        "https://hf-mirror.com/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv1280.task"
    private const val MAX_TOKENS = 512

    private var engine: LlmInference? = null

    @Volatile
    var state: String = "未加载"
        private set

    @Volatile
    var lastOutput: String = ""
        private set

    private var workerThread: android.os.HandlerThread? = null
    private var worker: android.os.Handler? = null

    @Synchronized
    private fun ensureWorker(): android.os.Handler {
        var h = worker
        if (h == null) {
            val t = android.os.HandlerThread("local-llm")
            t.start()
            workerThread = t
            h = android.os.Handler(t.looper)
            worker = h
        }
        return h
    }

    private fun <T> runOnWorker(timeoutMs: Long = 120000, block: () -> T): T? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        var error: Throwable? = null
        ensureWorker().post {
            try {
                result = block()
            } catch (t: Throwable) {
                error = t
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return null
        if (error != null) {
            state = "操作失败：" + (error!!.message ?: error!!.javaClass.simpleName)
            return null
        }
        return result
    }

    fun loadBlocking(ctx: Context): Boolean = runOnWorker(180000) { loadInternal(ctx) } ?: false

    private fun loadInternal(ctx: Context): Boolean {
        if (engine != null) return true
        val f = modelFile(ctx)
        if (!f.exists()) {
            state = "未导入模型"
            return false
        }
        return try {
            state = "加载中…"
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(f.absolutePath)
                .setMaxTokens(MAX_TOKENS)
                .build()
            engine = LlmInference.createFromOptions(ctx.applicationContext, options)
            state = "已就绪"
            true
        } catch (t: Throwable) {
            state = "加载失败：" + (t.message ?: t.javaClass.simpleName)
            engine = null
            false
        }
    }

    fun generateBlocking(prompt: String): String? = runOnWorker(180000) { generateInternal(prompt) }

    private fun generateInternal(prompt: String): String? {
        val e = engine ?: return null
        return try {
            val out = e.generateResponse(prompt)
            lastOutput = out ?: ""
            out
        } catch (t: Throwable) {
            state = "推理失败：" + (t.message ?: t.javaClass.simpleName)
            lastOutput = ""
            null
        }
    }

    fun modelFile(ctx: Context): File = File(ctx.filesDir, MODEL_DIR + "/" + MODEL_FILE)

    fun isImported(ctx: Context): Boolean = modelFile(ctx).exists()

    fun modelSizeMb(ctx: Context): Long = modelFile(ctx).length() / (1024 * 1024)

    fun countTokens(text: String): Int =
        runCatching { engine?.sizeInTokens(text) ?: 0 }.getOrDefault(0)

    fun unload() {
        runCatching { engine?.close() }
        engine = null
        state = "未加载"
    }
}