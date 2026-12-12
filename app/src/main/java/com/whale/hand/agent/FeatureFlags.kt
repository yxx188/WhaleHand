package com.whale.hand.agent

import android.content.Context
import android.content.SharedPreferences

object FeatureFlags {

    private const val PREF = "whale_flags"

    data class Flag(val key: String, val title: String, val desc: String, val default: Boolean = false)

    val ALL = listOf(
        Flag("auto_extract_memory", "任务结束自动提炼记忆", "预留：任务完成后让模型顺带提炼 1~3 条记忆候选"),
        Flag("skill_hint", "技能提示", "预留：命中已验证技能时在任务 prompt 里加一行提示"),
        Flag("network_log", "网络日志", "预留：记录最近 API 请求（Key 脱敏）"),
        Flag("conflict_review", "记忆冲突复核", "预留：写入相似但语义相反的记忆时标记待复核"),
        Flag("local_llm", "本地小模型决策（实验）", "用手机本地模型做单步决策。MediaPipe 兼容性不稳定，可能崩溃"),
        Flag("small_model_api", "API 小模型决策（实验）", "单步决策改用便宜的小模型 API，省 token"),
        Flag("loop_detect", "循环检测（实验）", "检测 Agent 打转（界面来回切换/同动作反复）并中止"),
        Flag("package_runtime", "包体运行时匹配（实验）", "截图匹配包体页面并跳过 LLM 导航（包体制作仍不稳定）"),
        Flag("entry_shortcuts", "桌面快捷方式（实验）", "长按 App 图标显示 开始任务/设置 快捷方式"),
        Flag("tree_crop", "页面树裁剪", "裁剪控件树省 token（2.9.2 优化）"),
        Flag("page_summary", "页面结构摘要", "给模型注入页面类型摘要（2.16.0 优化）")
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
