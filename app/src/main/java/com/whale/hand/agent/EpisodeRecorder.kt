package com.whale.hand.agent

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object EpisodeRecorder {

    private val lock = Any()

    private var episodeId: String = ""
    private var startedAt: Long = 0L
    private var goal: String = ""
    private var doneWhen: String = ""
    private var stepCount: Int = 0

    private const val TAG = "EpisodeRecorder"
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val TRASH_KEEP_DAYS = 7

    data class EpisodeSummary(
        val ep: String,
        val goal: String,
        val startAt: Long,
        val endAt: Long,
        val steps: Int,
        val exitReason: String,
        val success: Boolean,
        val pkg: String,
        val ended: Boolean
    )

    data class EpisodeStats(val days: Int, val episodes: Int, val bytes: Long)

    fun start(ctx: Context, goal: String, doneWhen: String) {
        if (!AgentConfig.recordEpisodes) return

        synchronized(lock) {
            episodeId = "ep_" + System.currentTimeMillis()
            startedAt = System.currentTimeMillis()
            this.goal = goal
            this.doneWhen = doneWhen
            stepCount = 0

            append(ctx, JSONObject().apply {
                put("ep", episodeId)
                put("ts", startedAt)
                put("type", "start")
                put("goal", goal)
                put("doneWhen", doneWhen)
            })
        }
    }

    fun step(
        ctx: Context,
        step: Int,
        pkg: String,
        tree: String,
        action: String,
        result: String,
        durationMs: Long
    ) {
        if (!AgentConfig.recordEpisodes) return

        synchronized(lock) {
            if (episodeId.isBlank()) return
            stepCount = step
            append(ctx, JSONObject().apply {
                put("ep", episodeId)
                put("ts", System.currentTimeMillis())
                put("type", "step")
                put("step", step)
                put("pkg", pkg)
                put("tree", tree.replace("\n", " ").take(200))
                put("action", action)
                put("result", result)
                put("ms", durationMs)
            })
        }
    }

    fun finish(
        ctx: Context,
        success: Boolean,
        reason: String,
        exitReason: String = ""
    ) {
        if (!AgentConfig.recordEpisodes) return

        synchronized(lock) {
            if (episodeId.isBlank()) return
            val er = exitReason.ifBlank { if (success) "done" else "unknown" }
            val end = System.currentTimeMillis()
            append(ctx, JSONObject().apply {
                put("ep", episodeId)
                put("ts", end)
                put("type", "end")
                put("goal", goal)
                put("doneWhen", doneWhen)
                put("success", success)
                put("exitReason", er)
                put("reason", reason)
                put("steps", stepCount)
                put("startedAt", startedAt)
                put("endedAt", end)
            })
            episodeId = ""
        }
    }

    fun currentEpisodeId(): String = synchronized(lock) { episodeId }

    fun loadEpisode(ctx: Context, epId: String): List<JSONObject> {
        if (epId.isBlank()) return emptyList()

        val dir = episodesDir(ctx)
        if (!dir.isDirectory) return emptyList()

        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(3)
            ?: return emptyList()

        val out = ArrayList<JSONObject>()
        for (f in files) {
            runCatching {
                f.forEachLine { line ->
                    val t = line.trim()
                    if (t.isBlank()) return@forEachLine
                    val o = runCatching { JSONObject(t) }.getOrNull()
                        ?: return@forEachLine
                    if (o.optString("ep") == epId) out.add(o)
                }
            }
        }
        out.sortBy { it.optLong("ts") }
        return out
    }

    private fun episodesDir(ctx: Context) = File(ctx.filesDir, "episodes")

    private fun trashDir(ctx: Context) = File(ctx.filesDir, "episodes_trash")

    fun list(ctx: Context): List<EpisodeSummary> {
        val dir = episodesDir(ctx)
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.sortedByDescending { it.name }
            ?: return emptyList()

        val rows = LinkedHashMap<String, EpisodeRow>()
        for (f in files) {
            runCatching {
                f.forEachLine { line ->
                    val t = line.trim()
                    if (t.isEmpty()) return@forEachLine
                    val o = runCatching { JSONObject(t) }.getOrNull() ?: return@forEachLine
                    val ep = o.optString("ep")
                    if (ep.isBlank()) return@forEachLine
                    val row = rows.getOrPut(ep) { EpisodeRow(ep) }
                    val ts = o.optLong("ts", 0L)
                    when (o.optString("type")) {
                        "start" -> {
                            if (row.goal.isBlank()) row.goal = o.optString("goal")
                            if (row.startAt == 0L) row.startAt = ts
                        }
                        "step" -> {
                            row.steps++
                            if (ts > row.lastTs) row.lastTs = ts
                            val pkg = o.optString("pkg")
                            if (pkg.isNotBlank()) row.pkg = pkg
                        }
                        "end" -> {
                            row.goal = o.optString("goal", row.goal)
                            row.success = o.optBoolean("success", false)
                            row.exitReason = o.optString("exitReason")
                            row.steps = o.optInt("steps", row.steps)
                            val sa = o.optLong("startedAt", 0L)
                            if (sa > 0) row.startAt = sa
                            val ea = o.optLong("endedAt", 0L)
                            row.lastTs = if (ea > 0) ea else ts
                            row.ended = true
                        }
                    }
                }
            }
        }
        return rows.values.map { it.toSummary() }.sortedByDescending { it.startAt }
    }

    fun stats(ctx: Context): EpisodeStats {
        val files = episodesDir(ctx)
            .listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            .orEmpty()
        var bytes = 0L
        for (f in files) bytes += f.length()
        return EpisodeStats(files.size, list(ctx).size, bytes)
    }

    fun delete(ctx: Context, epId: String): Boolean {
        val id = epId.trim()
        if (id.isBlank()) return false
        synchronized(lock) {
            val dir = episodesDir(ctx)
            if (!dir.isDirectory) return false
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }.orEmpty()
            var changed = false
            for (f in files) {
                val lines = runCatching { f.readLines() }.getOrNull() ?: continue
                val hit = lines.any { line ->
                    runCatching { JSONObject(line.trim()).optString("ep") == id }.getOrDefault(false)
                }
                if (!hit) continue
                MemoryBackup.snapshotFile(ctx, f, MemoryBackup.KIND_EPISODE)
                val kept = lines.filterNot { line ->
                    val o = runCatching { JSONObject(line.trim()) }.getOrNull()
                    o != null && o.optString("ep") == id
                }
                if (kept.isEmpty()) {
                    if (!f.delete() && f.exists()) Log.e(TAG, "过程记录删除失败：${f.name}")
                } else {
                    writeAtomically(f, kept.joinToString("\n") + "\n")
                }
                changed = true
            }
            return changed
        }
    }

    fun prune(ctx: Context, keepDays: Int): Int {
        synchronized(lock) {
            purgeTrash(ctx, TRASH_KEEP_DAYS * DAY_MS)
            if (keepDays <= 0) return 0
            val dir = episodesDir(ctx)
            if (!dir.isDirectory) return 0
            val limit = startOfToday(System.currentTimeMillis() - keepDays * DAY_MS)
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }.orEmpty()
            val trash = trashDir(ctx)
            if (!trash.isDirectory && !trash.mkdirs()) return 0
            var moved = 0
            for (f in files) {
                val day = dayOf(f) ?: continue
                if (day >= limit) continue
                val dest = File(trash, f.name)
                val ok = runCatching {
                    if (dest.exists()) dest.delete()
                    if (f.renameTo(dest)) {
                        true
                    } else {
                        f.copyTo(dest, overwrite = true)
                        f.delete()
                    }
                }.getOrDefault(false)
                if (ok) {
                    runCatching { dest.setLastModified(System.currentTimeMillis()) }
                    moved++
                }
            }
            return moved
        }
    }

    fun trashStats(ctx: Context): Pair<Int, Long> {
        val d = trashDir(ctx)
        if (!d.isDirectory) return 0 to 0L
        val files = d.listFiles { f -> f.isFile }.orEmpty()
        var bytes = 0L
        for (f in files) bytes += f.length()
        return files.size to bytes
    }

    fun clearTrash(ctx: Context) {
        synchronized(lock) {
            val d = trashDir(ctx)
            if (!d.isDirectory) return
            d.listFiles { f -> f.isFile }?.forEach { f -> runCatching { f.delete() } }
        }
    }

    fun exportAllText(ctx: Context): String {
        val sb = StringBuilder()
        sb.appendLine("# WhaleHand 过程记录")
        sb.appendLine("# 时间：" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()))
        sb.appendLine()
        val files = episodesDir(ctx)
            .listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.isEmpty()) {
            sb.appendLine("（还没有过程记录）")
        } else {
            for (f in files) {
                sb.appendLine("===== " + f.name + " =====")
                sb.appendLine(runCatching { f.readText() }.getOrDefault("（读取失败）"))
                sb.appendLine()
            }
        }
        for (name in arrayOf("cases.json", "skills.json")) {
            val f = File(ctx.filesDir, name)
            if (f.exists()) {
                sb.appendLine("===== " + name + " =====")
                sb.appendLine(runCatching { f.readText() }.getOrDefault("（读取失败）"))
            }
        }
        return sb.toString()
    }

    fun rawEpisodeText(ctx: Context, epId: String): String {
        val events = loadEpisode(ctx, epId)
        if (events.isEmpty()) return ""
        val start = events.firstOrNull { it.optString("type") == "start" }
        val end = events.lastOrNull { it.optString("type") == "end" }
        val sb = StringBuilder()

        val goal = end?.optString("goal").orEmpty().ifBlank {
            start?.optString("goal").orEmpty()
        }
        if (goal.isNotBlank()) sb.append("目标：").append(goal).append('\n')
        val doneWhen = end?.optString("doneWhen").orEmpty().ifBlank {
            start?.optString("doneWhen").orEmpty()
        }
        if (doneWhen.isNotBlank()) sb.append("完成判定：").append(doneWhen).append('\n')

        var lastPkg = ""
        for (o in events) {
            if (o.optString("type") != "step") continue
            val pkg = o.optString("pkg")
            if (pkg.isNotBlank() && pkg != lastPkg) {
                sb.append("〔应用：").append(pkg).append("〕\n")
                lastPkg = pkg
            }
            sb.append("第").append(o.optInt("step")).append("步 ")
                .append(o.optString("action"))
            val result = o.optString("result")
            if (result.isNotBlank()) sb.append(" → ").append(result)
            val ms = o.optLong("ms", 0L)
            if (ms > 0) sb.append("（").append(ms).append("ms）")
            sb.append('\n')
        }
        if (end != null) {
            val er = end.optString("exitReason").ifBlank {
                if (end.optBoolean("success")) "done" else "unknown"
            }
            sb.append("结束：").append(er)
                .append(" · ").append(end.optInt("steps")).append(" 步")
            val reason = end.optString("reason")
            if (reason.isNotBlank()) sb.append(" · ").append(reason)
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    private fun purgeTrash(ctx: Context, maxAgeMs: Long) {
        val d = trashDir(ctx)
        if (!d.isDirectory) return
        val limit = System.currentTimeMillis() - maxAgeMs
        d.listFiles { f -> f.isFile }?.forEach { f ->
            if (f.lastModified() < limit) runCatching { f.delete() }
        }
    }

    private fun startOfToday(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun dayOf(file: File): Long? {
        val name = file.name.substringBefore('.')
        if (name.length == 8) {
            val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
            fmt.isLenient = false
            val d = runCatching { fmt.parse(name) }.getOrNull()
            if (d != null) return startOfToday(d.time)
        }
        return startOfToday(file.lastModified())
    }

    private class EpisodeRow(val ep: String) {
        var goal = ""
        var startAt = 0L
        var lastTs = 0L
        var steps = 0
        var exitReason = ""
        var success = false
        var pkg = ""
        var ended = false

        fun toSummary(): EpisodeSummary = EpisodeSummary(
            ep = ep,
            goal = goal,
            startAt = if (startAt > 0) startAt else lastTs,
            endAt = if (ended) lastTs else 0L,
            steps = steps,
            exitReason = exitReason,
            success = success,
            pkg = pkg,
            ended = ended
        )
    }

    private fun append(ctx: Context, obj: JSONObject) {
        synchronized(lock) {
            try {
                val dir = File(ctx.filesDir, "episodes").apply { mkdirs() }
                val name = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                File(dir, "$name.jsonl").appendText(obj.toString() + "\n")
            } catch (e: Exception) {
                Log.e(TAG, "过程记录写入失败：${e.message}", e)
            }
        }
    }

    private fun writeAtomically(dst: File, text: String): Boolean {
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        return try {
            tmp.writeText(text)
            if (tmp.renameTo(dst)) {
                true
            } else {
                Log.w(TAG, "过程记录 rename 失败，回退直接写：${dst.name}")
                dst.writeText(text)
                runCatching { tmp.delete() }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "过程记录重写失败：${dst.name}，${e.message}", e)
            runCatching { tmp.delete() }
            false
        }
    }
}
