package com.whale.hand.devtools

import com.whale.hand.service.AgentAccessibilityService
import com.whale.hand.service.OverlayManager

object PackageEditSession {

    enum class State { IDLE, CAPTURING, CAPTURED }

    @Volatile
    var state: State = State.IDLE
        private set

    private var jpeg: ByteArray? = null
    private var tree: String = ""

    @Volatile
    var capturedPackage: String = ""
        private set

    @Volatile
    var onStateChanged: ((State) -> Unit)? = null

    fun requestCapture(): Boolean {
        if (state != State.IDLE) return false
        state = State.CAPTURING
        onStateChanged?.invoke(state)
        return true
    }

    fun captureNow(svc: AgentAccessibilityService): Boolean {
        if (state != State.CAPTURING) return false
        OverlayManager.hideForCapture()
        try {
            Thread.sleep(150)
            val j = runCatching { svc.screenshotJpeg(90) }.getOrNull()
            if (j == null) {
                state = State.IDLE
                onStateChanged?.invoke(state)
                return false
            }
            jpeg = j
            tree = runCatching { svc.dumpTree() }.getOrDefault("")
            capturedPackage = svc.lastPackage
            state = State.CAPTURED
            onStateChanged?.invoke(state)
            return true
        } finally {
            OverlayManager.showAfterCapture()
        }
    }

    fun consume(): Pair<ByteArray, String>? {
        if (state != State.CAPTURED) return null
        val j = jpeg
        if (j == null) {
            cancel()
            return null
        }
        val t = tree
        jpeg = null
        tree = ""
        state = State.IDLE
        onStateChanged?.invoke(state)
        return j to t
    }

    fun cancel() {
        jpeg = null
        tree = ""
        if (state != State.IDLE) {
            state = State.IDLE
            onStateChanged?.invoke(state)
        }
    }
}