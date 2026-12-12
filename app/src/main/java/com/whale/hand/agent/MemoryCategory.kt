package com.whale.hand.agent

object MemoryCategory {

    const val PATH = "path"
    const val FACT = "fact"
    const val RISK = "risk"
    const val PREF = "pref"
    const val MISC = "misc"

    data class Seed(val id: String, val name: String, val desc: String)

    val SEEDS: List<Seed> = listOf(
        Seed(PATH, "路径", "怎么走到某个页面：入口、按钮、步骤"),
        Seed(FACT, "事实", "设备或应用的稳定特性：设置项、开关、权限"),
        Seed(RISK, "风险", "容易踩坑的地方：敏感操作、危险动作"),
        Seed(PREF, "偏好", "用户习惯：常用、默认、时间偏好"),
        Seed(MISC, "其他", "暂时归不进前面几类的杂项")
    )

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

    fun label(id: String): String {
        val key = id.trim()
        return SEEDS.firstOrNull { it.id == key }?.name ?: "其他"
    }

    fun fromName(nameOrId: String): String? {
        val t = nameOrId.trim()
        if (t.isEmpty()) return null
        return SEEDS.firstOrNull { it.id.equals(t, true) || it.name == t }?.id
    }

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
