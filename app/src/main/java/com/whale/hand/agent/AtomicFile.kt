package com.whale.hand.agent

import android.util.Log
import java.io.File

object AtomicFile {

    private const val TAG = "AtomicFile"

    fun writeText(target: File, text: String): Boolean {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            runCatching { parent.mkdirs() }
        }
        val tmp = File(target.path + ".tmp")
        try {
            tmp.writeText(text)
        } catch (e: Exception) {
            Log.e(TAG, "写临时文件失败：" + tmp.path, e)
            return directWrite(target, text)
        }
        if (tmp.renameTo(target)) return true
        if (target.exists() && target.delete() && tmp.renameTo(target)) return true
        runCatching { tmp.delete() }
        Log.e(TAG, "rename 覆盖失败，退化为直接写：" + target.path)
        return directWrite(target, text)
    }

    private fun directWrite(target: File, text: String): Boolean = try {
        target.writeText(text)
        true
    } catch (e: Exception) {
        Log.e(TAG, "直接写文件失败：" + target.path, e)
        false
    }
}
