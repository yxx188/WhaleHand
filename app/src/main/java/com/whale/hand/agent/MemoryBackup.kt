package com.whale.hand.agent

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupItem(
    val name: String,
    val kind: String,
    val time: Long,
    val size: Long
)

object MemoryBackup {

    const val KIND_EPISODE = "过程记录"

    private const val DIR_NAME = "memory_backup"
    private const val KEEP_PER_KIND = 5
    private const val TAG = "MemoryBackup"

    private val lock = Any()

    private val FIXED_FILES = mapOf(
        "memory" to "memory.jsonl",
        "cases" to "cases.json",
        "skills" to "skills.json",
        "categories" to "categories.json"
    )

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR_NAME)

    private fun stamp(now: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))

    private fun kindOf(name: String): String {
        val i = name.indexOf("__")
        return if (i >= 0) name.substring(0, i) else name.substringBefore('_')
    }

    fun snapshot(ctx: Context, kind: String): Boolean {
        val name = FIXED_FILES[kind] ?: return false
        return snapshotFile(ctx, File(ctx.filesDir, name), kind)
    }

    fun snapshotFile(ctx: Context, file: File, kind: String): Boolean {
        if (!file.exists() || !file.isFile) return false
        synchronized(lock) {
            val d = dir(ctx)
            if (!d.isDirectory && !d.mkdirs()) return false
            return runCatching {
                val now = System.currentTimeMillis()
                val prefix = if (FIXED_FILES.containsKey(kind)) {
                    kind + "_" + stamp(now)
                } else {
                    kind + "__" + file.name + "__" + stamp(now)
                }
                var name = prefix + ".bak"
                var dest = File(d, name)
                var n = 0
                while (dest.exists()) {
                    n++
                    name = prefix + "_" + n + ".bak"
                    dest = File(d, name)
                }
                file.copyTo(dest, overwrite = false)
                pruneKind(ctx, kind)
                true
            }.getOrElse {
                Log.d(TAG, "备份失败：${it.message}")
                false
            }
        }
    }

    fun restore(ctx: Context, item: BackupItem): Boolean {
        synchronized(lock) {
            val src = File(dir(ctx), item.name)
            if (!src.exists() || !src.isFile) return false
            val target = targetOf(ctx, item) ?: return false
            val bytes = runCatching { src.readBytes() }.getOrNull() ?: return false
            if (target.exists()) snapshotFile(ctx, target, item.kind)
            return runCatching {
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                true
            }.getOrElse {
                Log.d(TAG, "恢复失败：${it.message}")
                false
            }
        }
    }

    private fun targetOf(ctx: Context, item: BackupItem): File? {
        FIXED_FILES[item.kind]?.let { return File(ctx.filesDir, it) }
        if (item.kind == KIND_EPISODE) {
            val parts = item.name.split("__")
            if (parts.size >= 3) {
                val orig = parts[1]
                if (orig.isNotBlank() && !orig.contains('/') && !orig.contains('\\')) {
                    return File(File(ctx.filesDir, "episodes"), orig)
                }
            }
        }
        return null
    }

    fun list(ctx: Context): List<BackupItem> {
        synchronized(lock) {
            val d = dir(ctx)
            if (!d.isDirectory) return emptyList()
            return d.listFiles { f -> f.isFile && f.name.endsWith(".bak") }
                ?.map { f -> BackupItem(f.name, kindOf(f.name), f.lastModified(), f.length()) }
                ?.sortedByDescending { it.time }
                .orEmpty()
        }
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            val d = dir(ctx)
            if (!d.isDirectory) return
            d.listFiles { f -> f.isFile && f.name.endsWith(".bak") }?.forEach { f ->
                runCatching { f.delete() }
            }
        }
    }

    private fun pruneKind(ctx: Context, kind: String) {
        val d = dir(ctx)
        if (!d.isDirectory) return
        val same = d.listFiles { f -> f.isFile && f.name.endsWith(".bak") && kindOf(f.name) == kind }
            ?: return
        if (same.size <= KEEP_PER_KIND) return
        same.sortedByDescending { it.lastModified() }
            .drop(KEEP_PER_KIND)
            .forEach { f -> runCatching { f.delete() } }
    }
}
