package com.whale.hand.agent

object PageSummary {

    data class Summary(
        val pkg: String,
        val taps: Int,
        val texts: Int,
        val inputs: Int,
        val listGroups: Int,
        val pageType: String
    ) {
        fun toPromptLine(): String = (
            "页面摘要：包名 " + pkg.ifBlank { "未知" } +
            " · 可点 " + taps + " · 文字 " + texts + " · 输入 " + inputs +
            " · 列表特征 " + listGroups + " 组 · 类型：" + pageType
        )
    }

    private val rx = Regex("""#(\d+) \[(TAP|TEXT|INPUT)\]""")
    private val sizeRx = Regex("""size=(\d+)x(\d+)""")

    fun fromTree(tree: String): Summary {
        var pkg = ""
        var taps = 0
        var texts = 0
        var inputs = 0
        val sizes = HashMap<String, Int>()
        for (line in tree.lines()) {
            if (line.startsWith("package:")) {
                pkg = line.substringAfter("package:").trim()
                continue
            }
            val m = rx.find(line) ?: continue
            when (m.groupValues[2]) {
                "TAP" -> taps++
                "INPUT" -> inputs++
                "TEXT" -> texts++
            }
            val sm = sizeRx.find(line) ?: continue
            val key = sm.groupValues[1] + "x" + sm.groupValues[2]
            sizes[key] = (sizes[key] ?: 0) + 1
        }
        val listGroups = sizes.count { it.value >= 3 }
        val pageType = when {
            inputs >= 2 -> "表单页"
            listGroups >= 1 && taps >= 3 -> "列表页"
            taps <= 5 && listGroups == 0 && texts >= 3 -> "详情/内容页"
            taps >= 8 -> "信息密集页（可能需滚动）"
            else -> "未知页面"
        }
        return Summary(pkg, taps, texts, inputs, listGroups, pageType)
    }
}