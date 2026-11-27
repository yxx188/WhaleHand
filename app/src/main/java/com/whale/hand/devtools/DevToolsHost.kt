package com.whale.hand.devtools

import android.content.Context

/**
 * 开发版工具入口。
 * 使用版源码里没有任何地方调用 install()，所以 available 恒为 false，抽屉里不会出现入口。
 * 开发版由 src/dev 里的 DevProvider 在启动时注册。
 */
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
