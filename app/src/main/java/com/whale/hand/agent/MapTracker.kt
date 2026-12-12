package com.whale.hand.agent

object MapTracker {

    @Volatile var pageHits: Int = 0
        private set
    @Volatile var navAttempts: Int = 0
        private set
    @Volatile var navSuccess: Int = 0
        private set

    fun reset() {
        pageHits = 0
        navAttempts = 0
        navSuccess = 0
    }

    fun onPageHit() {
        pageHits++
    }

    fun onNavAttempt() {
        navAttempts++
    }

    fun onNavSuccess() {
        navSuccess++
    }

    val skippedLlm: Int get() = navSuccess

    fun summary(): String {
        if (pageHits == 0 && navAttempts == 0) return "（无包体命中）"
        val rate = if (navAttempts > 0) navSuccess * 100 / navAttempts else 0
        return "包体命中 " + pageHits + " 页 · 导航 " + navAttempts + " 次/成功 " +
            navSuccess + "（" + rate + "%）· 省模型调用 " + skippedLlm + " 次"
    }
}