package com.whale.hand.devtools

import android.content.Context

object DevToolsHost {

    @Volatile
    private var launcher: ((Context) -> Unit)? = null

    val available: Boolean
        get() = launcher != null

    fun install(fn: (Context) -> Unit) {
        launcher = fn
    }

    fun open(ctx: Context) {
        launcher?.invoke(ctx)
    }
}
