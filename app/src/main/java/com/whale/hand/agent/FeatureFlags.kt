package com.whale.hand.agent

import android.content.Context
import android.content.SharedPreferences

/**
 * 实验特性开关：默认全部关闭，只有开发版操作台能改。
 * 正式版里这些开关保持默认值，行为和使用版一致。
 */
object FeatureFlags {

    private const val PREF = "whale_flags"

    data class Flag(val key: String, val title: String, val desc: String, val default: Boolean = false)

    val ALL = listOf(
        Flag("auto_extract_memory", "任务结束自动提炼记忆", "预留：任务完成后让模型顺带提炼 1~3 条记忆候选"),
        Flag("skill_hint", "技能提示", "预留：命中已验证技能时在任务 prompt 里加一行提示"),
        Flag("network_log", "网络日志", "预留：记录最近 API 请求（Key 脱敏）"),
        Flag("conflict_review", "记忆冲突复核", "预留：写入相似但语义相反的记忆时标记待复核")
    )

    private lateinit var sp: SharedPreferences
    private val cache = HashMap<String, Boolean>()

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        cache.clear()
        for (f in ALL) cache[f.key] = sp.getBoolean(f.key, f.default)
    }

    fun isOn(key: String): Boolean = cache[key] == true

    fun set(ctx: Context, key: String, on: Boolean) {
        if (!::sp.isInitialized) init(ctx)
        cache[key] = on
        sp.edit().putBoolean(key, on).apply()
    }

    fun flag(key: String): Flag? = ALL.firstOrNull { it.key == key }
}
