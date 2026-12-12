package com.whale.hand.agent

object TokenTracker {

    @Volatile var promptTokens: Long = 0L
        private set
    @Volatile var completionTokens: Long = 0L
        private set
    @Volatile var requests: Int = 0
        private set

    @Volatile var requestChars: Long = 0L
        private set

    @Volatile var maxRequestChars: Int = 0
        private set

    fun reset() {
        promptTokens = 0L
        completionTokens = 0L
        requests = 0
        requestChars = 0L
        maxRequestChars = 0
    }

    fun add(prompt: Int, completion: Int, bodyChars: Int) {
        promptTokens += prompt
        completionTokens += completion
        requestChars += bodyChars
        if (bodyChars > maxRequestChars) maxRequestChars = bodyChars
        requests++
    }

    fun summary(): String {
        if (requests == 0) return "（本局没有模型请求）"
        return fmt(promptTokens) + " in / " + fmt(completionTokens) + " out · " +
            requests + " 次 · 单次最大 " + fmt(maxRequestChars.toLong()) + " 字"
    }

    private fun fmt(n: Long): String =
        if (n >= 1000) String.format("%.1fk", n / 1000.0) else n.toString()
}