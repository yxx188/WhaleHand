package com.whale.hand.agent

import android.content.Context
import com.whale.hand.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object DebugMirror {

    private const val TAG = "DebugMirror"

    fun dir(ctx: Context): File {
        val base = ctx.getExternalFilesDir("debug") ?: File(ctx.filesDir, "debug")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun writeState(ctx: Context, state: JSONObject) {
        runCatching {
            state.put("updatedAt", System.currentTimeMillis())
            state.put("version", BuildConfig.VERSION_NAME)
            AtomicFile.writeText(File(dir(ctx), "agent_state.json"), state.toString(2))
        }
    }

    fun mirrorAll(ctx: Context) {
        val d = dir(ctx)

        listOf("memory.jsonl", "skills.json", "cases.json", "categories.json").forEach { name ->
            runCatching {
                val src = File(ctx.filesDir, name)
                if (src.exists()) {
                    src.copyTo(File(d, name), overwrite = true)
                }
            }
        }

        listOf("chats", "episodes").forEach { sub ->
            runCatching {
                val src = File(ctx.filesDir, sub)
                if (src.exists()) copyDir(src, File(d, sub))
            }
        }

        runCatching {
            val sp = ctx.getSharedPreferences("whale_config", Context.MODE_PRIVATE)
            val obj = JSONObject()
            sp.all.forEach { (k, v) ->
                val secret = k.contains("key", true) || k.contains("secret", true) || k.contains("token", true)
                obj.put(k, if (secret) "***" else v.toString())
            }
            AtomicFile.writeText(File(d, "config.json"), obj.toString(2))
        }

        runCatching {
            val meta = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("versionCode", BuildConfig.VERSION_CODE)
                .put("mirroredAt", System.currentTimeMillis())
                .put("debugDir", d.absolutePath)
            AtomicFile.writeText(File(d, "meta.json"), meta.toString(2))
        }
    }

    private fun copyDir(src: File, dst: File) {
        if (!dst.exists()) dst.mkdirs()
        val kids = src.listFiles() ?: return
        for (f in kids) {
            runCatching {
                if (f.isDirectory) copyDir(f, File(dst, f.name))
                else f.copyTo(File(dst, f.name), overwrite = true)
            }
        }
    }
}