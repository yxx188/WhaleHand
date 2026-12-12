package com.whale.hand.agent

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Skill(
    val id: String,
    val name: String,
    val keywords: List<String>,
    val steps: List<String>,
    val successCount: Int
)

object SkillStore {

    private const val TAG = "SkillStore"
    private const val PROMOTE_COUNT = 3
    private const val MAX_SKILLS = 30

    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, "skills.json")

    private fun loadSkillsOrNull(ctx: Context): List<Skill>? = synchronized(lock) {
        val f = file(ctx)
        if (!f.exists()) return@synchronized emptyList()
        try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = runCatching { arr.getJSONObject(i) }.getOrNull() ?: return@mapNotNull null
                val steps = o.optJSONArray("steps")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }
                }.orEmpty()
                val kws = o.optJSONArray("keywords")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }
                }.orEmpty()
                Skill(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    keywords = kws,
                    steps = steps,
                    successCount = o.optInt("successCount", 0)
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "技能库读取失败（保留原文件）：${e.message}", e)
            null
        }
    }

    private fun loadSkills(ctx: Context): List<Skill> = loadSkillsOrNull(ctx) ?: emptyList()

    fun list(ctx: Context): List<Skill> = loadSkills(ctx)

    private fun saveSkills(ctx: Context, list: List<Skill>): Boolean = synchronized(lock) {
        val text = try {
            val arr = JSONArray()
            for (s in list) {
                arr.put(JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("keywords", JSONArray(s.keywords))
                    put("steps", JSONArray(s.steps))
                    put("successCount", s.successCount)
                })
            }
            arr.toString(2)
        } catch (e: Exception) {
            Log.e(TAG, "技能库序列化失败：${e.message}", e)
            return@synchronized false
        }
        writeAtomic(ctx, text)
    }

    private fun writeAtomic(ctx: Context, text: String): Boolean {
        val dst = file(ctx)
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        return try {
            tmp.writeText(text)
            if (tmp.renameTo(dst)) {
                true
            } else {
                Log.w(TAG, "技能库 rename 失败，回退直接写")
                dst.writeText(text)
                runCatching { tmp.delete() }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "技能库写入失败：${e.message}", e)
            runCatching { tmp.delete() }
            false
        }
    }

    fun match(ctx: Context, goal: String): Skill? {
        val hit = loadSkills(ctx).firstOrNull { s ->
            s.keywords.any { k -> k.length >= 2 && goal.contains(k, ignoreCase = true) }
        } ?: return null

        Log.d(TAG, "命中技能：${hit.name}（成功 ${hit.successCount} 次）")
        Log.d(TAG, "步骤序列：${hit.steps.joinToString(" → ")}")
        return hit
    }

    fun extract(ctx: Context, episodeId: String) {
        val events = EpisodeRecorder.loadEpisode(ctx, episodeId)
        if (events.isEmpty()) return

        val start = events.firstOrNull { it.optString("type") == "start" } ?: return
        val end = events.lastOrNull { it.optString("type") == "end" } ?: return

        val exitReason = end.optString("exitReason").ifBlank {
            if (end.optBoolean("success")) "done" else "unknown"
        }
        if (exitReason != "done") return

        val goal = end.optString("goal", start.optString("goal", "")).trim()
        if (goal.length < 2) return

        val steps = events.filter { it.optString("type") == "step" }
            .map { it.optString("action").trim() }
            .filter { it.isNotBlank() }
        if (steps.size < 2) return

        synchronized(lock) {
            val list = loadSkillsOrNull(ctx)?.toMutableList() ?: return

            val storedName = goal.take(40)
            val storedSteps = steps.take(12)
            val idx = list.indexOfFirst { it.name == storedName && it.steps == storedSteps }

            if (idx >= 0) {
                val old = list[idx]
                val bumped = old.copy(successCount = old.successCount + 1)
                list[idx] = bumped
                if (bumped.successCount == PROMOTE_COUNT) {
                    Log.d(TAG, "技能固化：${bumped.name}（${bumped.steps.size} 步）")
                }
            } else {
                list.add(
                    Skill(
                        id = "sk_" + System.currentTimeMillis(),
                        name = storedName,
                        keywords = keywordsOf(goal),
                        steps = storedSteps,
                        successCount = 1
                    )
                )
            }

            val trimmed = list
                .sortedByDescending { it.successCount }
                .take(MAX_SKILLS)

            saveSkills(ctx, trimmed)
        }
    }

    private fun keywordsOf(goal: String): List<String> {
        val cleaned = goal.replace(Regex("""[\s\p{P}]+"""), " ")
        return cleaned.split(" ")
            .map { it.trim() }
            .filter { it.length in 2..6 }
            .distinct()
            .take(4)
    }

    fun updateKeywords(ctx: Context, id: String, keywords: List<String>): Boolean {
        val clean = keywords.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(6)
        synchronized(lock) {
            val list = loadSkills(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return false
            MemoryBackup.snapshot(ctx, "skills")
            list[idx] = list[idx].copy(keywords = clean)
            saveSkills(ctx, list)
            return true
        }
    }

    fun delete(ctx: Context, id: String): Boolean {
        synchronized(lock) {
            val list = loadSkills(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return false
            MemoryBackup.snapshot(ctx, "skills")
            list.removeAt(idx)
            saveSkills(ctx, list)
            return true
        }
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            MemoryBackup.snapshot(ctx, "skills")
            val ok = runCatching { file(ctx).delete() }.getOrDefault(false)
            if (!ok && file(ctx).exists()) Log.e(TAG, "技能库删除失败")
        }
    }
}
