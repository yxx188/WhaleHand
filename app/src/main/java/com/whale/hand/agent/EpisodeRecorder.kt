package com.whale.hand.agent

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 任务过程记录：每个任务一行 start、每步一行 step、结尾一行 end。
 * 文件位置：filesDir/episodes/yyyyMMdd.jsonl
 * V1.2 只负责记录，V1.3 用它做回放、评估、案例生成。
 */
object EpisodeRecorder {

    private val lock = Any()

    private var episodeId: String = ""
    private var startedAt: Long = 0L
    private var goal: String = ""
    private var doneWhen: String = ""
    private var stepCount: Int = 0

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val TRASH_KEEP_DAYS = 7

    /** 一局过程记录的摘要（记忆中心列表用） */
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

    /** 过程记录的占用统计 */
    data class EpisodeStats(val days: Int, val episodes: Int, val bytes: Long)

    fun start(ctx: Context, goal: String, doneWhen: String) {
        if (!AgentConfig.recordEpisodes) return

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

    /**
     * @param success 兼容旧字段，仍写入
     * @param exitReason V1.3 枚举值；空则由 success 推导
     */
    fun finish(
        ctx: Context,
        success: Boolean,
        reason: String,
        exitReason: String = ""
    ) {
        if (!AgentConfig.recordEpisodes) return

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

    /** 给 V1.3 用 */
    fun currentEpisodeId(): String = episodeId

    /**
     * 按 epId 读取一整局的记录。
     * 不猜日期：扫 episodes/ 最近 3 个文件按 ep 匹配，天然兼容跨零点任务。
     * 只读盘，不碰任何单例字段，可安全在子线程调用。
     */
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

    // ---------------- 记忆中心：过程记录管理 ----------------

    private fun episodesDir(ctx: Context) = File(ctx.filesDir, "episodes")

    private fun trashDir(ctx: Context) = File(ctx.filesDir, "episodes_trash")

    /**
     * 列出全部过程记录，新的在前。
     * 一行坏了跳过；start 与 end 可能落在相邻两天的文件里，这里按 ep 合并。
     */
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
                            // 跨零点时 end 可能先被读到，这里不覆盖 ended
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

    /** 过程记录占用：日期文件个数 / 局数 / 总字节 */
    fun stats(ctx: Context): EpisodeStats {
        val files = episodesDir(ctx)
            .listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            .orEmpty()
        var bytes = 0L
        for (f in files) bytes += f.length()
        return EpisodeStats(files.size, list(ctx).size, bytes)
    }

    /**
     * 删除一局：先把当日文件快照到 memory_backup，再重写该文件剔除此 ep 的行。
     */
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
                runCatching {
                    if (kept.isEmpty()) f.delete() else f.writeText(kept.joinToString("\n") + "\n")
                }
                changed = true
            }
            return changed
        }
    }

    /**
     * 清理：keepDays=0 不清理；>0 把早于保留期的日期文件移到回收站，
     * 回收站里超过 7 天的彻底删。返回移动的文件数。
     */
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

    /** 回收站占用：文件数 + 字节数 */
    fun trashStats(ctx: Context): Pair<Int, Long> {
        val d = trashDir(ctx)
        if (!d.isDirectory) return 0 to 0L
        val files = d.listFiles { f -> f.isFile }.orEmpty()
        var bytes = 0L
        for (f in files) bytes += f.length()
        return files.size to bytes
    }

    /** 清空回收站 */
    fun clearTrash(ctx: Context) {
        synchronized(lock) {
            val d = trashDir(ctx)
            if (!d.isDirectory) return
            d.listFiles { f -> f.isFile }?.forEach { f -> runCatching { f.delete() } }
        }
    }

    /** 导出的过程记录全文：episodes + cases.json + skills.json（沿用原数据设置页的格式） */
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

    /**
     * 一局过程记录的可读全文：目标 → 每步「第 N 步 动作 → 结果」→ 结束原因。
     * 记忆中心详情弹层按行展示 / 复制用。
     */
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

    /** 回收站里超过 maxAgeMs 的文件彻底删 */
    private fun purgeTrash(ctx: Context, maxAgeMs: Long) {
        val d = trashDir(ctx)
        if (!d.isDirectory) return
        val limit = System.currentTimeMillis() - maxAgeMs
        d.listFiles { f -> f.isFile }?.forEach { f ->
            if (f.lastModified() < limit) runCatching { f.delete() }
        }
    }

    /** 当天 0 点 */
    private fun startOfToday(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** 从 yyyyMMdd 文件名算当天 0 点；文件名不可靠时退回 mtime */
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
            runCatching {
                val dir = File(ctx.filesDir, "episodes").apply { mkdirs() }
                val name = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                File(dir, "$name.jsonl").appendText(obj.toString() + "\n")
            }
        }
    }
}
