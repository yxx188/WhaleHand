package com.whale.hand.agent

object TreeCropper {

    private const val MAX_LINES = 60
    private const val MAX_CHARS = 4000

    fun crop(
        tree: String,
        keepKeywords: List<String> = emptyList(),
        maxLines: Int = MAX_LINES,
        maxChars: Int = MAX_CHARS
    ): String {
        if (tree.isBlank()) return tree
        val lines = tree.lines()
        val header = lines.firstOrNull { it.startsWith("package:") }.orEmpty()
        val body = lines.filter { it.startsWith("#") }
        if (body.isEmpty()) return tree

        val taps = ArrayList<String>()
        val texts = ArrayList<String>()
        for (l in body) {
            when {
                l.contains("[TAP]") || l.contains("[INPUT]") -> taps.add(l)
                l.contains("[TEXT]") -> texts.add(l)
            }
        }

        val prioritized = ArrayList<String>()
        val rest = ArrayList<String>()
        for (t in texts) {
            if (keepKeywords.any { k -> k.isNotBlank() && t.contains(k, ignoreCase = true) }) prioritized.add(t)
            else rest.add(t)
        }

        val kept = ArrayList<String>(taps)
        var chars = taps.sumOf { it.length } + header.length
        fun tryAdd(l: String) {
            if (kept.size >= maxLines) return
            if (chars + l.length > maxChars) return
            kept.add(l)
            chars += l.length
        }
        prioritized.forEach { tryAdd(it) }
        for (r in rest) tryAdd(r)

        kept.sortBy { line ->
            line.substringAfter('#').substringBefore(' ').toIntOrNull() ?: Int.MAX_VALUE
        }

        val sb = StringBuilder()
        if (header.isNotBlank()) sb.append(header).append('\n')
        kept.forEach { sb.append(it).append('\n') }
        val dropped = body.size - kept.size
        if (dropped > 0) sb.append("(已裁剪 ").append(dropped).append(" 个非关键节点)\n")
        return sb.toString()
    }
}