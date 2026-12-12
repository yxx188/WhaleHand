package com.whale.hand.agent

object ElementScorer {

    const val THRESHOLD_OK = 80
    const val THRESHOLD_WARN = 55

    fun score(expect: String, label: String): Int {
        val e = expect.trim()
        val l = label.trim()
        if (e.isEmpty() || l.isEmpty()) return 0
        if (l == e) return 100
        if (l.contains(e, ignoreCase = true)) return 90
        if (e.contains(l, ignoreCase = true) && l.length >= 2) return 80
        val maxLen = maxOf(e.length, l.length)
        if (maxLen == 0) return 0
        val dist = levenshtein(e.lowercase(), l.lowercase())
        val sim = 1.0 - dist.toDouble() / maxLen
        return (sim * 100).toInt().coerceIn(0, 79)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(
                    prev[j] + 1,
                    cur[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }
}