package com.whale.hand.agent

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TaskLogStore {

    const val VERDICT_NONE = 0
    const val VERDICT_OK = 1
    const val VERDICT_BAD = 2

    private const val MAX_FILES = 10
    private const val TAG = "TaskLogStore"

    private val lock = Any()

    @Volatile
    private var currentId = ""

    data class TaskLog(
        val id: String,
        val goal: String,
        val startAt: Long,
        val endAt: Long,
        val steps: Int,
        val exitReason: String,
        val verdict: Int,
        val lineCount: Int,
        val ep: String = ""
    )

    private fun dir(ctx: Context) = File(ctx.filesDir, "tasklogs")

    private fun file(ctx: Context, id: String) = File(dir(ctx), "$id.jsonl")

    private fun exportDir(ctx: Context): File? {
        val base = ctx.getExternalFilesDir("logs") ?: return null
        val d = File(base, "tasklogs")
        runCatching { d.mkdirs() }
        return d
    }

    private fun mirror(ctx: Context, id: String) {
        if (id.isBlank()) return
        runCatching {
            val src = file(ctx, id)
            if (!src.exists()) return@runCatching
            val dstDir = exportDir(ctx) ?: return@runCatching
            AtomicFile.writeText(File(dstDir, "$id.jsonl"), src.readText())
        }.onFailure { Log.e(TAG, "镜像任务日志到外部目录失败：" + id, it) }
    }

    fun current(): String = currentId

    fun begin(ctx: Context, goal: String): String {
        val id = "t_" + System.currentTimeMillis()
        synchronized(lock) {
            currentId = id
            runCatching { dir(ctx).mkdirs() }
            val head = JSONObject()
            head.put("id", id)
            head.put("goal", goal.take(120))
            head.put("startAt", System.currentTimeMillis())
            head.put("endAt", 0L)
            head.put("steps", 0)
            head.put("exitReason", "")
            head.put("verdict", VERDICT_NONE)
            head.put("ep", "")
            if (!AtomicFile.writeText(file(ctx, id), head.toString() + "\n")) {
                Log.e(TAG, "创建任务日志失败：" + id)
            }
            mirror(ctx, id)
            prune(ctx)
        }
        return id
    }

    fun line(ctx: Context, text: String) {
        if (text.isBlank()) return
        val id = currentId
        if (id.isBlank()) return
        val body = text.replace('\n', ' ').take(400)
        synchronized(lock) {
            if (currentId != id) return
            runCatching {
                val f = file(ctx, id)
                if (f.exists()) f.appendText(body + "\n")
            }.onFailure { Log.e(TAG, "追加任务日志失败：" + id, it) }
            mirror(ctx, id)
        }
    }

    fun end(ctx: Context, exitReason: String, steps: Int) {
        synchronized(lock) {
            val id = currentId
            if (id.isBlank()) return
            runCatching {
                val f = file(ctx, id)
                if (f.exists()) {
                    val lines = f.readLines().toMutableList()
                    if (lines.isNotEmpty()) {
                        val head = runCatching { JSONObject(lines[0]) }.getOrNull()
                        if (head != null) {
                            head.put("endAt", System.currentTimeMillis())
                            head.put("steps", steps)
                            head.put("exitReason", exitReason)
                            lines[0] = head.toString()
                            if (!AtomicFile.writeText(f, lines.joinToString("\n") + "\n")) {
                                Log.e(TAG, "写任务日志结尾失败：" + id)
                            }
                        }
                    }
                }
            }.onFailure { Log.e(TAG, "写任务日志结尾失败：" + id, it) }
            mirror(ctx, id)
            if (currentId == id) currentId = ""
        }
    }

    fun list(ctx: Context): List<TaskLog> {
        val d = dir(ctx)
        if (!d.isDirectory) return emptyList()
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val lines = f.readLines()
                val head = if (lines.isNotEmpty()) JSONObject(lines[0]) else JSONObject()
                TaskLog(
                    id = head.optString("id").ifBlank { f.nameWithoutExtension },
                    goal = head.optString("goal"),
                    startAt = head.optLong("startAt", f.lastModified()),
                    endAt = head.optLong("endAt", 0L),
                    steps = head.optInt("steps", 0),
                    exitReason = head.optString("exitReason"),
                    verdict = head.optInt("verdict", VERDICT_NONE),
                    lineCount = (lines.size - 1).coerceAtLeast(0),
                    ep = head.optString("ep")
                )
            }.getOrNull()
        }.sortedByDescending { it.startAt }
    }

    fun read(ctx: Context, id: String): String {
        val f = file(ctx, id)
        if (!f.exists()) return ""
        return runCatching {
            val lines = f.readLines()
            if (lines.isEmpty()) "" else lines.drop(1).joinToString("\n")
        }.getOrDefault("")
    }

    fun setVerdict(ctx: Context, id: String, verdict: Int) {
        var ep = ""
        synchronized(lock) {
            runCatching {
                val f = file(ctx, id)
                if (f.exists()) {
                    val lines = f.readLines().toMutableList()
                    if (lines.isNotEmpty()) {
                        val head = runCatching { JSONObject(lines[0]) }.getOrNull()
                        if (head != null) {
                            head.put("verdict", verdict)
                            ep = head.optString("ep")
                            lines[0] = head.toString()
                            if (!AtomicFile.writeText(f, lines.joinToString("\n") + "\n")) {
                                Log.e(TAG, "写任务判决失败：" + id)
                            }
                        }
                    }
                }
            }.onFailure { Log.e(TAG, "写任务判决失败：" + id, it) }
        }
        mirror(ctx, id)
        if ((verdict == VERDICT_OK || verdict == VERDICT_BAD) && ep.isNotBlank()) {
            runCatching { ExperienceStore.markVerdict(ctx, ep, verdict == VERDICT_OK) }
        }
    }

    fun attachEpisode(ctx: Context, epId: String) {
        if (epId.isBlank()) return
        val id = currentId
        if (id.isBlank()) return
        synchronized(lock) {
            runCatching {
                val f = file(ctx, id)
                if (f.exists()) {
                    val lines = f.readLines().toMutableList()
                    if (lines.isNotEmpty()) {
                        val head = runCatching { JSONObject(lines[0]) }.getOrNull()
                        if (head != null) {
                            head.put("ep", epId)
                            lines[0] = head.toString()
                            if (!AtomicFile.writeText(f, lines.joinToString("\n") + "\n")) {
                                Log.e(TAG, "把过程记录写进任务日志失败：" + id)
                            }
                        }
                    }
                }
            }.onFailure { Log.e(TAG, "把过程记录写进任务日志失败：" + id, it) }
        }
        mirror(ctx, id)
    }

    fun findByEpisode(ctx: Context, ep: String): TaskLog? {
        val id = ep.trim()
        if (id.isBlank()) return null
        return list(ctx).firstOrNull { it.ep == id }
    }

    fun delete(ctx: Context, id: String) {
        synchronized(lock) {
            runCatching { file(ctx, id).delete() }
            runCatching { exportDir(ctx)?.let { File(it, "$id.jsonl").delete() } }
        }
    }

    fun prune(ctx: Context) {
        val d = dir(ctx)
        if (!d.isDirectory) return
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedByDescending { it.lastModified() }.drop(MAX_FILES)
            .forEach { old -> runCatching { old.delete() } }
    }

    fun label(log: TaskLog): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val mark = when (log.verdict) {
            VERDICT_OK -> "✓ "
            VERDICT_BAD -> "✗ "
            else -> "· "
        }
        val head = when {
            log.verdict == VERDICT_OK -> "完成"
            log.verdict == VERDICT_BAD -> "不满意"
            log.exitReason == "done" -> "完成"
            log.exitReason == "manual_stop" -> "手动停止"
            log.exitReason == "step_limit" -> "步数用尽"
            log.exitReason == "no_progress" -> "没进展"
            log.exitReason == "blocked" -> "被拦下"
            log.exitReason == "error" -> "出错"
            else -> "结束"
        }
        val goal = log.goal.ifBlank { "（没有目标）" }.take(18)
        return "$mark${fmt.format(Date(log.startAt))}  $goal  ${log.steps}步 · $head"
    }
}
