package com.whale.hand.agent

/**
 * 记忆分类：5 个内置种子 + AI 随案例新增 + 人工合并。
 *
 * 分类 id 落在 memory.jsonl / cases.json 的 cat 字段里：
 * - 内置种子是固定英文 id（path / fact / risk / pref / misc），中文名只用于展示
 * - AI 或人工新建的分类由 CategoryStore 生成稳定 id（c_xxx），改名不换 id
 *
 * 分类只影响展示、筛选和注入标签，不改变记忆本身的作用域与等级。
 */
object MemoryCategory {

    const val PATH = "path"
    const val FACT = "fact"
    const val RISK = "risk"
    const val PREF = "pref"
    const val MISC = "misc"

    /** 一个内置种子分类 */
    data class Seed(val id: String, val name: String, val desc: String)

    /** 顺序：路径 / 事实 / 风险 / 偏好 / 其他 */
    val SEEDS: List<Seed> = listOf(
        Seed(PATH, "路径", "怎么走到某个页面：入口、按钮、步骤"),
        Seed(FACT, "事实", "设备或应用的稳定特性：设置项、开关、权限"),
        Seed(RISK, "风险", "容易踩坑的地方：敏感操作、危险动作"),
        Seed(PREF, "偏好", "用户习惯：常用、默认、时间偏好"),
        Seed(MISC, "其他", "暂时归不进前面几类的杂项")
    )

    // 规则分类的关键词，列表顺序就是优先级
    private val riskWords = listOf(
        "支付", "转账", "密码", "验证码", "指纹", "删除", "卸载",
        "扣费", "授权", "隐私", "危险", "小心", "别碰"
    )
    private val pathWords = listOf(
        "→", "进入", "点击", "打开", "长按", "返回",
        "下一步", "右上角", "左上角", "下滑", "上滑"
    )
    private val factWords = listOf(
        "设置", "开关", "权限", "通知", "亮度", "音量", "蓝牙",
        "WLAN", "页面", "按钮", "入口", "界面", "菜单"
    )
    private val prefWords = listOf(
        "喜欢", "习惯", "常用", "默认", "一般", "偏好",
        "晚上", "早上", "不要打扰"
    )

    /** id → 中文名；不认识的 id 一律显示「其他」 */
    fun label(id: String): String {
        val key = id.trim()
        return SEEDS.firstOrNull { it.id == key }?.name ?: "其他"
    }

    /** 中文名或 id → 种子 id；不认识 → null（AI 新增的分类归 CategoryStore 管） */
    fun fromName(nameOrId: String): String? {
        val t = nameOrId.trim()
        if (t.isEmpty()) return null
        return SEEDS.firstOrNull { it.id.equals(t, true) || it.name == t }?.id
    }

    /**
     * 解析「[路径]内容」「[path]内容」这类分类前缀（兼容全角括号）。
     * @return (分类 id, 去掉前缀后的内容)；不是分类前缀返回 null
     */
    fun parseTag(raw: String): Pair<String, String>? {
        val t = raw.trim()
        if (t.length < 3) return null
        val close = when (t[0]) {
            '[' -> ']'
            '【' -> '】'
            '［' -> '］'
            else -> return null
        }
        val end = t.indexOf(close)
        if (end <= 1) return null
        val id = fromName(t.substring(1, end)) ?: return null
        val body = t.substring(end + 1).trim()
        if (body.isEmpty()) return null
        return id to body
    }

    /** 规则分类器：不调 API，按关键词优先级兜底 */
    fun classify(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return MISC
        if (riskWords.any { t.contains(it) }) return RISK
        if (pathWords.any { t.contains(it) }) return PATH
        if (factWords.any { t.contains(it, ignoreCase = true) }) return FACT
        if (prefWords.any { t.contains(it) }) return PREF
        return MISC
    }
}
