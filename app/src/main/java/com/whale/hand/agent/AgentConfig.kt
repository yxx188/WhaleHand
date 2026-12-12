package com.whale.hand.agent

import android.content.Context
import android.content.SharedPreferences

object AgentConfig {

    private const val PREF = "whale_config"
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    var apiUrl: String
        get() = ModelStore.current()?.apiUrl?.takeIf { it.isNotBlank() }
            ?: sp.getString("api_url", "https://api.deepseek.com/v1/chat/completions")!!
        set(v) { sp.edit().putString("api_url", v).apply() }

    var apiKey: String
        get() = ModelStore.current()?.apiKey?.takeIf { it.isNotBlank() }
            ?: sp.getString("api_key", "")!!
        set(v) { sp.edit().putString("api_key", v).apply() }

    var model: String
        get() = ModelStore.current()?.model?.takeIf { it.isNotBlank() }
            ?: sp.getString("model", "deepseek-chat")!!
        set(v) { sp.edit().putString("model", v).apply() }

    var previewEnabled: Boolean
        get() = sp.getBoolean("preview_enabled", true)
        set(v) { sp.edit().putBoolean("preview_enabled", v).apply() }

    var previewStyle: Int
        get() = sp.getInt("preview_style", 0)
        set(v) { sp.edit().putInt("preview_style", v).apply() }

    var previewColor: Int
        get() = sp.getInt("preview_color", 0xFF38BDF8.toInt())
        set(v) { sp.edit().putInt("preview_color", v).apply() }

    var visionEnabled: Boolean
        get() = sp.getBoolean("vision_enabled", false)
        set(v) { sp.edit().putBoolean("vision_enabled", v).apply() }

    var decideMode: Int
        get() = sp.getInt("decide_mode", 0)
        set(v) { sp.edit().putInt("decide_mode", v).apply() }

    var visionUrl: String
        get() = sp.getString(
            "vision_url",
            "https://open.bigmodel.cn/api/paas/v4/chat/completions"
        )!!
        set(v) { sp.edit().putString("vision_url", v).apply() }

    var visionKey: String
        get() = sp.getString("vision_key", "")!!
        set(v) { sp.edit().putString("vision_key", v).apply() }

    var visionModel: String
        get() = sp.getString("vision_model", "glm-4v-flash")!!
        set(v) { sp.edit().putString("vision_model", v).apply() }

    var floatingInput: Boolean
        get() = sp.getBoolean("floating_input", false)
        set(v) { sp.edit().putBoolean("floating_input", v).apply() }

    var dotY: Int
        get() = sp.getInt("dot_y", 0)
        set(v) { sp.edit().putInt("dot_y", v.coerceIn(0, 80)).apply() }

    var chatPrompt: String
        get() = sp.getString("chat_prompt", "")!!
        set(v) {
            sp.edit().putString("chat_prompt", v).apply()
        }

    var themeMode: Int
        get() = sp.getInt("theme_mode", 0)
        set(v) { sp.edit().putInt("theme_mode", v).apply() }

    var recordEpisodes: Boolean
        get() = sp.getBoolean("record_episodes", true)
        set(v) { sp.edit().putBoolean("record_episodes", v).apply() }

    var memoryTaskLimit: Int
        get() = sp.getInt("memory_task_limit", 24).coerceIn(0, 200)
        set(v) { sp.edit().putInt("memory_task_limit", v.coerceIn(0, 200)).apply() }

    var memoryChatLimit: Int
        get() = sp.getInt("memory_chat_limit", 16).coerceIn(0, 200)
        set(v) { sp.edit().putInt("memory_chat_limit", v.coerceIn(0, 200)).apply() }

    var memoryShowLevel: Boolean
        get() = sp.getBoolean("memory_show_level", true)
        set(v) { sp.edit().putBoolean("memory_show_level", v).apply() }

    var episodeKeepDays: Int
        get() = sp.getInt("episode_keep_days", 30).coerceIn(0, 3650)
        set(v) { sp.edit().putInt("episode_keep_days", v.coerceIn(0, 3650)).apply() }

    var unlimited: Boolean
        get() = sp.getBoolean("unlimited", false)
        set(v) { sp.edit().putBoolean("unlimited", v).apply() }

    @Volatile
    var unlockedInProcess: Boolean = false
        private set

    fun unlockInProcess() {
        unlockedInProcess = true
    }

    private const val PASS_B64 = "SGkyMDI2"

    fun isEasterCode(input: String): Boolean {
        val t = input.trim()
        if (t.isEmpty()) return false
        val code = runCatching {
            String(
                android.util.Base64.decode(PASS_B64, android.util.Base64.DEFAULT),
                Charsets.UTF_8
            )
        }.getOrDefault("")
        return code.isNotEmpty() && t == code
    }
}
