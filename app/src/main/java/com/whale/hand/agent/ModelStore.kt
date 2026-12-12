package com.whale.hand.agent

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class ModelProfile(
    val id: String,
    val name: String,
    val apiUrl: String,
    val apiKey: String,
    val model: String,
    val kind: String = KIND_TEXT,
    val thinkingMode: String = THINK_NONE,
    val nativeParams: String = "",
    val defaultEffort: Int = 1,
    val lastEffort: Int = -1
) {
    companion object {
        const val KIND_TEXT = "text"
        const val KIND_VISION = "vision"
        const val KIND_SMALL = "small"
        const val THINK_NONE = "none"
        const val THINK_DEEPSEEK = "deepseek"
        const val THINK_EFFORT = "effort"
    }
}

object ModelStore {

    private const val PREF = "whale_models"
    private const val KEY_LIST = "profiles"
    private const val KEY_CURRENT = "current_id"

    private lateinit var sp: SharedPreferences
    private val cache = ArrayList<ModelProfile>()
    private var currentId: String = ""

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        load()
        migrateIfEmpty(ctx)
    }

    private fun load() {
        cache.clear()
        currentId = sp.getString(KEY_CURRENT, "").orEmpty()
        val raw = sp.getString(KEY_LIST, "").orEmpty()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) cache.add(fromJson(arr.getJSONObject(i)))
            }
        }
    }

    private fun migrateIfEmpty(ctx: Context) {
        if (cache.isNotEmpty()) return
        val old = ctx.getSharedPreferences("whale_config", Context.MODE_PRIVATE)
        val url = old.getString("api_url", "").orEmpty()
        val key = old.getString("api_key", "").orEmpty()
        val model = old.getString("model", "").orEmpty()
        val vUrl = old.getString("vision_url", "").orEmpty()
        val vKey = old.getString("vision_key", "").orEmpty()
        val vModel = old.getString("vision_model", "").orEmpty()

        if (url.isNotBlank() || model.isNotBlank()) {
            val p = ModelProfile(
                id = "p_default",
                name = "默认模型",
                apiUrl = url.ifBlank { "https://api.deepseek.com/chat/completions" },
                apiKey = key,
                model = model.ifBlank { "deepseek-flash" },
                kind = ModelProfile.KIND_TEXT,
                thinkingMode = ModelProfile.THINK_DEEPSEEK,
                defaultEffort = 1
            )
            cache.add(p)
            currentId = p.id
        }
        if (vModel.isNotBlank()) {
            val vp = ModelProfile(
                id = "p_vision",
                name = "视觉外挂",
                apiUrl = vUrl.ifBlank { "https://open.bigmodel.cn/api/paas/v4/chat/completions" },
                apiKey = vKey,
                model = vModel,
                kind = ModelProfile.KIND_VISION,
                thinkingMode = ModelProfile.THINK_NONE
            )
            cache.add(vp)
        }
        save()
    }

    private fun save() {
        val arr = JSONArray()
        cache.forEach { arr.put(toJson(it)) }
        sp.edit().putString(KEY_LIST, arr.toString()).putString(KEY_CURRENT, currentId).apply()
    }

    private fun fromJson(o: JSONObject) = ModelProfile(
        id = o.optString("id"),
        name = o.optString("name"),
        apiUrl = o.optString("apiUrl"),
        apiKey = o.optString("apiKey"),
        model = o.optString("model"),
        kind = o.optString("kind", ModelProfile.KIND_TEXT),
        thinkingMode = o.optString("thinkingMode", ModelProfile.THINK_NONE),
        nativeParams = o.optString("nativeParams", ""),
        defaultEffort = o.optInt("defaultEffort", 1),
        lastEffort = o.optInt("lastEffort", -1)
    )

    private fun toJson(p: ModelProfile) = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("apiUrl", p.apiUrl)
        put("apiKey", p.apiKey)
        put("model", p.model)
        put("kind", p.kind)
        put("thinkingMode", p.thinkingMode)
        put("nativeParams", p.nativeParams)
        put("defaultEffort", p.defaultEffort)
        put("lastEffort", p.lastEffort)
    }

    fun profiles(): List<ModelProfile> = cache.toList()

    fun textProfiles(): List<ModelProfile> =
        cache.filter { it.kind != ModelProfile.KIND_VISION && it.kind != ModelProfile.KIND_SMALL }

    fun visionProfiles(): List<ModelProfile> =
        cache.filter { it.kind == ModelProfile.KIND_VISION }

    fun activeVisionProfile(): ModelProfile? {
        if (!::sp.isInitialized) return null
        fun complete(p: ModelProfile): Boolean =
            p.kind == ModelProfile.KIND_VISION &&
                p.apiUrl.isNotBlank() && p.apiKey.isNotBlank() && p.model.isNotBlank()
        get(currentId)?.let { if (complete(it)) return it }
        return visionProfiles().firstOrNull { complete(it) }
    }

    fun upsertVision(apiUrl: String, apiKey: String, model: String): ModelProfile? {
        if (!::sp.isInitialized) return null
        val base = activeVisionProfile()
            ?: visionProfiles().firstOrNull()
            ?: ModelProfile(
                id = newId(),
                name = "视觉外挂",
                apiUrl = apiUrl,
                apiKey = apiKey,
                model = model,
                kind = ModelProfile.KIND_VISION,
                thinkingMode = ModelProfile.THINK_NONE
            )
        val p = base.copy(apiUrl = apiUrl, apiKey = apiKey, model = model)
        upsert(p)
        if (currentId == p.id) {
            currentId = textProfiles().firstOrNull()?.id ?: ""
            save()
        }
        return p
    }

    fun smallProfiles(): List<ModelProfile> =
        cache.filter { it.kind == ModelProfile.KIND_SMALL }

    fun activeSmallProfile(): ModelProfile? {
        if (!::sp.isInitialized) return null
        fun complete(p: ModelProfile): Boolean =
            p.kind == ModelProfile.KIND_SMALL &&
                p.apiUrl.isNotBlank() && p.apiKey.isNotBlank() && p.model.isNotBlank()
        return smallProfiles().firstOrNull { complete(it) }
    }

    fun upsertSmall(apiUrl: String, apiKey: String, model: String): ModelProfile? {
        if (!::sp.isInitialized) return null
        val base = activeSmallProfile()
            ?: smallProfiles().firstOrNull()
            ?: ModelProfile(
                id = newId(),
                name = "小模型",
                apiUrl = apiUrl,
                apiKey = apiKey,
                model = model,
                kind = ModelProfile.KIND_SMALL,
                thinkingMode = ModelProfile.THINK_NONE
            )
        val p = base.copy(apiUrl = apiUrl, apiKey = apiKey, model = model)
        upsert(p)
        if (currentId == p.id) {
            currentId = textProfiles().firstOrNull()?.id ?: ""
            save()
        }
        return p
    }

    fun get(id: String): ModelProfile? = cache.firstOrNull { it.id == id }

    fun current(): ModelProfile? {
        if (cache.isEmpty()) return null
        return get(currentId) ?: textProfiles().firstOrNull() ?: cache.first()
    }

    fun currentId(): String = current()?.id ?: ""

    fun setCurrent(id: String) {
        if (cache.any { it.id == id }) {
            currentId = id
            save()
        }
    }

    fun upsertCurrent(
        apiUrl: String? = null,
        apiKey: String? = null,
        model: String? = null
    ): Boolean {
        if (!::sp.isInitialized) return false
        val cur = current()?.takeIf { it.kind != ModelProfile.KIND_VISION }
            ?: textProfiles().firstOrNull()
            ?: ModelProfile(
                id = "p_default",
                name = "默认模型",
                apiUrl = apiUrl ?: "https://api.deepseek.com/chat/completions",
                apiKey = apiKey.orEmpty(),
                model = model ?: "deepseek-chat",
                kind = ModelProfile.KIND_TEXT,
                thinkingMode = ModelProfile.THINK_DEEPSEEK
            )
        val p = cur.copy(
            apiUrl = apiUrl ?: cur.apiUrl,
            apiKey = apiKey ?: cur.apiKey,
            model = model ?: cur.model
        )
        upsert(p)
        if (current()?.kind == ModelProfile.KIND_VISION) setCurrent(p.id)
        return true
    }

    fun newId(): String = "p_" + System.currentTimeMillis()

    fun upsert(p: ModelProfile) {
        val i = cache.indexOfFirst { it.id == p.id }
        if (i >= 0) cache[i] = p else cache.add(p)
        if (currentId.isBlank()) currentId = p.id
        save()
    }

    fun delete(id: String): Boolean {
        val target = get(id) ?: return false
        if (target.kind != ModelProfile.KIND_VISION && textProfiles().size <= 1) return false
        cache.removeAll { it.id == id }
        if (currentId == id) {
            currentId = textProfiles().firstOrNull()?.id ?: ""
        }
        save()
        return true
    }

    fun ensureAtLeastOne(): Boolean = textProfiles().isNotEmpty()

    fun effortFor(id: String, fallback: Int = 1): Int {
        val p = get(id) ?: return fallback
        return if (p.lastEffort in 0..4) p.lastEffort else p.defaultEffort.coerceIn(0, 4)
    }

    fun setLastEffort(id: String, level: Int) {
        val p = get(id) ?: return
        if (level !in 0..4) return
        upsert(p.copy(lastEffort = level))
    }

    fun resetLastEffort(id: String) {
        val p = get(id) ?: return
        upsert(p.copy(lastEffort = -1))
    }
}
