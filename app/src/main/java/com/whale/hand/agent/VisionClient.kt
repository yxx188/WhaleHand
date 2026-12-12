package com.whale.hand.agent

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

object VisionClient {

    private val SUMMARY_WORDS = arrayOf(
        "总结", "概括", "讲了什么", "内容是什么", "介绍", "说说", "大致", "整体", "剧情", "故事"
    )

    fun describe(jpeg: ByteArray, context: String = "", lookingFor: String = ""): String {
        val profile = ModelStore.activeVisionProfile()
        val key = profile?.apiKey?.takeIf { it.isNotBlank() } ?: AgentConfig.visionKey
        require(key.isNotBlank()) { "视觉外挂的 Key 没填" }
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)

        val focus = if (lookingFor.isBlank()) "" else
            "本次重点：" + lookingFor + "\n如果屏幕上已出现它的证据，把原文逐字抄下来；没出现就明确写「没有看到」。\n"

        val prompt = """
你是手机屏幕图像识别器。看这张截图，用中文简洁输出：
1. 当前是哪个 App 的什么页面（桌面 / 文件夹 / 应用内 / 加载画面）
2. 可点击的按钮/图标/输入框分别是什么，在屏幕的大致方位（上/中/下、左/中/右）
3. 页面上有没有"加载中""正在启动""更新"之类的提示
${focus}${if (context.isBlank()) "" else "补充背景：" + context}
只描述你看到的内容，不要给操作建议。200 字以内。
""".trimIndent()

        return postVision(profile, key, prompt, b64)
    }

    fun describeVideoFrame(jpeg: ByteArray, timeSec: Int, totalSec: Int, userQuestion: String): String {
        val profile = ModelStore.activeVisionProfile()
        val key = profile?.apiKey?.takeIf { it.isNotBlank() } ?: AgentConfig.visionKey
        require(key.isNotBlank()) { "视觉外挂的 Key 没填" }
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)

        val ask = if (userQuestion.isBlank()) "" else
            "\n用户的问题是：「" + userQuestion.take(200) + "」\n如果画面里有能回答它的线索（人物、出处、字幕、标题），请重点描述。"
        val novel = isSummaryQuestion(userQuestion)
        val style = if (novel) {
            "请用写小说的口吻描述这一帧的画面（有画面感、有情节感，像小说叙述）：\n"
        } else {
            ""
        }
        val tail = if (novel) {
            "把这些要素串成一段叙述，不要分条罗列。"
        } else {
            "尽量详细描述看到的内容，不要给操作建议。"
        }
        val prompt = """
你在看一段视频的画面（第 ${timeSec} 秒 / 全片 ${totalSec} 秒）。
${style}请用中文描述这一帧：
1. 画面里有哪些人物/角色：外貌、发色、服装、显著特征
2. 场景和环境（室内/室外、什么场所）
3. 画面上出现的文字、标题、字幕、水印（逐字抄下来）
4. 如果你能认出角色或作品，直接说出名字；认不出就只描述特征$ask
$tail
""".trimIndent()
        return postVision(profile, key, prompt, b64)
    }

    private fun isSummaryQuestion(question: String): Boolean {
        if (question.isBlank()) return false
        return SUMMARY_WORDS.any { question.contains(it) }
    }

    private fun postVision(profile: ModelProfile?, key: String, prompt: String, b64: String): String {
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", prompt))
            put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
            )
        }

        val model = profile?.model?.takeIf { it.isNotBlank() } ?: AgentConfig.visionModel
        val url = profile?.apiUrl?.takeIf { it.isNotBlank() } ?: AgentConfig.visionUrl

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.1)
            put("messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", content)
            ))
        }.toString()

        val raw = LlmClient.postJson(url, key, body)
        return JSONObject(raw)
            .getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
            .trim()
    }
}