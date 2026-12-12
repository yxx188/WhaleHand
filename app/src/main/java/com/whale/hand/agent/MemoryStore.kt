package com.whale.hand.agent

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MemoryStore {

    const val SCOPE_GLOBAL = "global"

    const val IMPORT_REPLACE = 0
    const val IMPORT_MERGE = 1
    const val IMPORT_APPEND = 2

    private const val TAG = "MemoryStore"
    private const val FILE_NAME = "memory.jsonl"
    private const val LEGACY_NAME = "AgentMemory.txt"
    private const val MAX_ENTRIES = 200
    private const val MAX_HITS = 9
    private const val MAX_INJECT = 24
    private const val TEXT_LIMIT = 80
    private const val FORGET_MS = 30L * 24L * 60L * 60L * 1000L

    private val lock = Any()

    internal val LOCK: Any get() = lock

    private val idPattern = Regex("""\bid\s*=\s*\d+""", RegexOption.IGNORE_CASE)
    private val coordPattern = Regex("""\(\s*\d{2,4}\s*,\s*\d{2,4}\s*\)""")
    private val hashPattern = Regex("""#\d+""")

    data class Entry(
        val scope: String,
        val text: String,
        val hits: Int,
        val updatedAt: Long,
        val ep: String,
        val cat: String = ""
    ) {
        val level: String get() = MemoryStore.levelOf(hits)
    }

    data class Note(val scope: String, val text: String, val cat: String)

    data class Stats(val total: Int, val verified: Int, val observed: Int, val assumed: Int)

    data class UpdateResult(val ok: Boolean, val merged: Boolean, val message: String)

    fun levelOf(hits: Int): String = when {
        hits >= 3 -> "verified"
        hits == 2 -> "observed"
        else -> "assumed"
    }

    fun levelTag(level: String): String = when (level) {
        "verified" -> "[已验证]"
        "observed" -> "[观察]"
        else -> "[假设]"
    }

    private fun file(ctx: Context) = File(ctx.filesDir, FILE_NAME)

    fun load(ctx: Context): List<Entry> = synchronized(lock) {
        migrateIfNeeded(ctx)
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        runCatching {
            f.forEachLine { line ->
                val t = line.trim()
                if (t.isNotEmpty()) {
                    val o = runCatching { JSONObject(t) }.getOrNull()
                    if (o != null) {
                        val text = o.optString("text").trim()
                        if (text.isNotEmpty()) {
                            out.add(
                                Entry(
                                    scope = o.optString("scope", SCOPE_GLOBAL)
                                        .ifBlank { SCOPE_GLOBAL },
                                    text = text,
                                    hits = o.optInt("hits", 1).coerceIn(1, MAX_HITS),
                                    updatedAt = o.optLong("updatedAt", 0L),
                                    ep = o.optString("ep"),
                                    cat = o.optString("cat").ifBlank {
                                        MemoryCategory.classify(text)
                                    }
                                )
                            )
                        }
                    }
                }
            }
        }.onFailure { Log.e(TAG, "读取 memory.jsonl 失败", it) }
        out
    }

    private fun saveAll(ctx: Context, list: List<Entry>) {
        runCatching {
            val sb = StringBuilder()
            for (e in list) {
                val o = JSONObject()
                o.put("scope", e.scope)
                o.put("text", e.text)
                o.put("hits", e.hits)
                o.put("updatedAt", e.updatedAt)
                o.put("ep", e.ep)
                o.put("cat", e.cat)
                sb.append(o.toString()).append('\n')
            }
            if (!AtomicFile.writeText(file(ctx), sb.toString())) {
                Log.e(TAG, "memory.jsonl 写入失败，本次 " + list.size + " 条没落盘")
            }
        }.onFailure { Log.e(TAG, "memory.jsonl 序列化失败", it) }
    }

    private fun migrateIfNeeded(ctx: Context) {
        val f = file(ctx)
        if (f.exists()) return
        val legacy = File(ctx.filesDir, LEGACY_NAME)
        if (!legacy.exists()) return

        val now = System.currentTimeMillis()
        val list = ArrayList<Entry>()
        runCatching {
            legacy.readLines().forEach { raw ->
                var t = raw.trim().trimStart('-', '•').trim()
                var hits = 1
                if (t.startsWith("[已验证]")) {
                    hits = 3
                    t = t.removePrefix("[已验证]").trim()
                } else if (t.startsWith("[观察]")) {
                    hits = 2
                    t = t.removePrefix("[观察]").trim()
                } else if (t.startsWith("[假设]")) {
                    hits = 1
                    t = t.removePrefix("[假设]").trim()
                }
                if (t.length >= 2) {
                    list.add(Entry(SCOPE_GLOBAL, t.take(TEXT_LIMIT), hits, now, ""))
                }
            }
        }.onFailure { Log.e(TAG, "迁移旧记忆 " + LEGACY_NAME + " 失败", it) }
        saveAll(ctx, trim(list, now))
    }

    fun recall(ctx: Context, pkg: String, limit: Int = MAX_INJECT): List<Entry> {
        val p = pkg.trim()
        return load(ctx)
            .filter { it.scope == SCOPE_GLOBAL || (p.isNotEmpty() && it.scope == p) }
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
            .take(limit)
    }

    fun recallText(ctx: Context, pkg: String): String {
        val list = recall(ctx, pkg)
        if (list.isEmpty()) return ""
        val sb = StringBuilder()
        for (e in list) {
            val scopeTag = if (e.scope == SCOPE_GLOBAL) "（通用）" else "（本应用）"
            sb.append("- ").append(levelTag(e.level)).append(scopeTag)
                .append(' ').append(e.text).append('\n')
        }
        return sb.toString().trim()
    }

    fun promptBlock(ctx: Context, pkg: String, limit: Int, showTags: Boolean): String {
        if (limit <= 0) return ""
        val list = recall(ctx, pkg, limit)
        if (list.isEmpty()) return ""
        return renderBlock(ctx, list, showTags)
    }

    fun chatPromptBlock(ctx: Context, limit: Int, showTags: Boolean): String {
        if (limit <= 0) return ""
        val all = load(ctx)
        val globals = all.filter { it.scope == SCOPE_GLOBAL }
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
        val apps = all.filter { it.scope != SCOPE_GLOBAL && it.hits >= 3 }
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
        val list = (globals + apps).take(limit)
        if (list.isEmpty()) return ""
        return renderBlock(ctx, list, showTags)
    }

    fun catLabel(ctx: Context, cat: String): String {
        val id = cat.trim()
        if (id.isEmpty()) return MemoryCategory.label(MemoryCategory.MISC)
        MemoryCategory.fromName(id)?.let { return MemoryCategory.label(it) }
        return CategoryStore.find(ctx, id)?.name ?: MemoryCategory.label(id)
    }

    private fun renderBlock(ctx: Context, list: List<Entry>, showTags: Boolean): String {
        val categories = if (showTags) CategoryStore.list(ctx) else emptyList()
        val sb = StringBuilder()
        for (e in list) {
            val scopeTag = if (e.scope == SCOPE_GLOBAL) "（通用）" else "（本应用）"
            sb.append("- ")
            if (showTags) {
                val cat = e.cat.ifBlank { MemoryCategory.classify(e.text) }
                val catName = categories.firstOrNull { it.id == cat }?.name
                    ?: MemoryCategory.label(cat)
                sb.append('[').append(levelName(e.level)).append('·')
                    .append(catName).append(']')
            }
            sb.append(scopeTag).append(e.text).append('\n')
        }
        return sb.toString().trim()
    }

    private fun levelName(level: String): String = when (level) {
        "verified" -> "已验证"
        "observed" -> "观察"
        else -> "假设"
    }

    fun sanitize(raw: String): String {
        val t = raw.trim().replace('\n', ' ').trim()
        if (t.length < 3) return ""
        val bad = idPattern.containsMatchIn(t) ||
            coordPattern.containsMatchIn(t) ||
            hashPattern.containsMatchIn(t)
        if (bad) return ""
        return t.take(TEXT_LIMIT)
    }

    fun splitScope(raw: String): Pair<String, String> {
        var t = raw.trim()
        val lower = t.lowercase(Locale.US)
        if (lower.startsWith("global:")) {
            t = t.substring(7).trim()
            return SCOPE_GLOBAL to t
        }
        if (t.startsWith("global：")) {
            t = t.substring(7).trim()
            return SCOPE_GLOBAL to t
        }
        if (t.startsWith("通用:")) {
            t = t.substring(3).trim()
            return SCOPE_GLOBAL to t
        }
        if (t.startsWith("通用：")) {
            t = t.substring(3).trim()
            return SCOPE_GLOBAL to t
        }
        return "" to t
    }

    fun commit(ctx: Context, notes: List<Note>, pkg: String, episode: String): Int {
        if (notes.isEmpty()) return 0
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val now = System.currentTimeMillis()
            var touched = 0
            for (n in notes) {
                val text = sanitize(n.text)
                if (text.isEmpty()) continue
                val scope = n.scope.ifBlank { pkg.trim().ifBlank { SCOPE_GLOBAL } }
                val cat = n.cat.ifBlank { MemoryCategory.classify(text) }
                val key = norm(text)
                val idx = list.indexOfFirst { it.scope == scope && norm(it.text) == key }
                if (idx >= 0) {
                    val old = list[idx]
                    val sameEpisode = episode.isNotBlank() && old.ep == episode
                    val hits = if (sameEpisode) old.hits else (old.hits + 1).coerceAtMost(MAX_HITS)
                    list[idx] = old.copy(
                        hits = hits,
                        updatedAt = now,
                        ep = old.ep.ifBlank { episode },
                        cat = old.cat.ifBlank { cat }
                    )
                    touched++
                } else {
                    list.add(Entry(scope, text, 1, now, episode, cat))
                    touched++
                }
            }
            saveAll(ctx, trim(list, now))
            return touched
        }
    }

    fun reinforceByCase(ctx: Context, pkg: String, path: String, pitfall: String): Int {
        val p = pkg.trim()
        val probe = norm("$path $pitfall")
        if (probe.length < 2) return 0
        val probeGrams = bigrams(probe)
        if (probeGrams.isEmpty()) return 0

        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val now = System.currentTimeMillis()
            var bumped = 0
            for (i in list.indices) {
                val e = list[i]
                if (e.scope != SCOPE_GLOBAL && (p.isEmpty() || e.scope != p)) continue
                val sim = jaccard(probeGrams, bigrams(norm(e.text)))
                if (sim >= 0.2) {
                    list[i] = e.copy(
                        hits = (e.hits + 1).coerceAtMost(MAX_HITS),
                        updatedAt = now
                    )
                    bumped++
                }
            }
            if (bumped > 0) saveAll(ctx, trim(list, now))
            return bumped
        }
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            MemoryBackup.snapshot(ctx, "memory")
            runCatching { file(ctx).delete() }
        }
    }

    fun count(ctx: Context): Int = load(ctx).size

    fun add(ctx: Context, scope: String, text: String, cat: String): Boolean {
        val body = cleanText(text) ?: return false
        val s = scope.trim().ifBlank { SCOPE_GLOBAL }
        val c = resolveCat(ctx, body, cat)
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val key = norm(body)
            if (list.any { it.scope == s && norm(it.text) == key }) return false
            MemoryBackup.snapshot(ctx, "memory")
            val now = System.currentTimeMillis()
            list.add(Entry(s, body, 1, now, "", c))
            saveAll(ctx, trim(list, now))
            return true
        }
    }

    fun update(
        ctx: Context,
        scope: String,
        oldText: String,
        newScope: String,
        newText: String,
        newCat: String
    ): UpdateResult {
        val oldScope = scope.trim().ifBlank { SCOPE_GLOBAL }
        val oldKey = norm(oldText)
        if (oldKey.isEmpty()) return UpdateResult(false, false, "没找到这条记忆")
        val body = cleanText(newText) ?: return UpdateResult(false, false, "内容至少 2 个字")
        val newKey = norm(body)
        val requestedCat = newCat.trim()
        val resolvedCat = if (requestedCat.isEmpty()) "" else resolveCat(ctx, body, requestedCat)
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val idx = list.indexOfFirst { it.scope == oldScope && norm(it.text) == oldKey }
            if (idx < 0) return UpdateResult(false, false, "没找到这条记忆")
            val old = list[idx]
            val targetScope = newScope.trim().ifBlank { oldScope }
            val clash = list.indexOfFirst {
                it.scope == targetScope && norm(it.text) == newKey
            }
            MemoryBackup.snapshot(ctx, "memory")
            val now = System.currentTimeMillis()
            if (clash >= 0 && clash != idx) {
                val hit = list[clash]
                list[clash] = hit.copy(
                    hits = maxOf(hit.hits, old.hits),
                    updatedAt = now,
                    ep = hit.ep.ifBlank { old.ep },
                    cat = if (resolvedCat.isNotEmpty()) resolvedCat else hit.cat
                )
                list.removeAt(idx)
                saveAll(ctx, trim(list, now))
                return UpdateResult(true, true, "和已有的「" + hit.text + "」合并了")
            }
            list[idx] = old.copy(
                scope = targetScope,
                text = body,
                updatedAt = now,
                cat = when {
                    resolvedCat.isNotEmpty() -> resolvedCat
                    old.cat.isNotEmpty() -> old.cat
                    else -> MemoryCategory.classify(body)
                }
            )
            saveAll(ctx, trim(list, now))
            return UpdateResult(true, false, "已保存")
        }
    }

    fun delete(ctx: Context, scope: String, text: String): Boolean {
        val s = scope.trim().ifBlank { SCOPE_GLOBAL }
        val key = norm(text)
        if (key.isEmpty()) return false
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val idx = list.indexOfFirst { it.scope == s && norm(it.text) == key }
            if (idx < 0) return false
            MemoryBackup.snapshot(ctx, "memory")
            val now = System.currentTimeMillis()
            list.removeAt(idx)
            saveAll(ctx, trim(list, now))
            return true
        }
    }

    fun setHits(ctx: Context, scope: String, text: String, hits: Int): Boolean {
        val s = scope.trim().ifBlank { SCOPE_GLOBAL }
        val key = norm(text)
        if (key.isEmpty()) return false
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val idx = list.indexOfFirst { it.scope == s && norm(it.text) == key }
            if (idx < 0) return false
            MemoryBackup.snapshot(ctx, "memory")
            val now = System.currentTimeMillis()
            list[idx] = list[idx].copy(
                hits = hits.coerceIn(1, MAX_HITS),
                updatedAt = now
            )
            saveAll(ctx, trim(list, now))
            return true
        }
    }

    fun setCategory(ctx: Context, scope: String, text: String, cat: String): Boolean {
        val s = scope.trim().ifBlank { SCOPE_GLOBAL }
        val key = norm(text)
        if (key.isEmpty()) return false
        val c = resolveCat(ctx, text, cat)
        synchronized(lock) {
            val list = load(ctx).toMutableList()
            val idx = list.indexOfFirst { it.scope == s && norm(it.text) == key }
            if (idx < 0) return false
            MemoryBackup.snapshot(ctx, "memory")
            val now = System.currentTimeMillis()
            list[idx] = list[idx].copy(cat = c, updatedAt = now)
            saveAll(ctx, trim(list, now))
            return true
        }
    }

    fun stats(ctx: Context): Stats {
        val list = load(ctx)
        var verified = 0
        var observed = 0
        var assumed = 0
        for (e in list) {
            when (e.level) {
                "verified" -> verified++
                "observed" -> observed++
                else -> assumed++
            }
        }
        return Stats(list.size, verified, observed, assumed)
    }

    fun categoryStats(ctx: Context): List<Pair<String, Int>> {
        val counts = HashMap<String, Int>()
        for (e in load(ctx)) {
            val c = e.cat.ifBlank { MemoryCategory.classify(e.text) }
            counts[c] = (counts[c] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    fun findByEpisode(ctx: Context, ep: String): List<Entry> {
        val id = ep.trim()
        if (id.isEmpty()) return emptyList()
        return load(ctx)
            .filter { it.ep == id }
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
    }

    private fun cleanText(raw: String): String? {
        val t = raw.trim().replace('\n', ' ').trim()
        if (t.length < 2) return null
        return t.take(TEXT_LIMIT)
    }

    private fun resolveCat(ctx: Context, text: String, cat: String): String {
        val c = cat.trim()
        if (c.isEmpty()) return MemoryCategory.classify(text)
        MemoryCategory.fromName(c)?.let { return it }
        CategoryStore.find(ctx, c)?.let { return it.id }
        return MemoryCategory.classify(text)
    }

    fun editText(ctx: Context): String {
        val list = load(ctx)
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
        val sb = StringBuilder()
        for (e in list) {
            sb.append(e.scope).append(" :: ").append(e.text).append('\n')
        }
        return sb.toString().trim()
    }

    fun saveFromText(ctx: Context, text: String): Int {
        synchronized(lock) {
            val old = load(ctx)
            val now = System.currentTimeMillis()
            val out = ArrayList<Entry>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val sep = line.indexOf("::")
                val scope: String
                var body: String
                if (sep > 0) {
                    scope = line.substring(0, sep).trim().ifBlank { SCOPE_GLOBAL }
                    body = line.substring(sep + 2).trim()
                } else {
                    scope = SCOPE_GLOBAL
                    body = line
                }
                if (body.length < 2) continue
                body = body.take(TEXT_LIMIT)
                val key = norm(body)
                val prev = old.firstOrNull { it.scope == scope && norm(it.text) == key }
                out.add(
                    Entry(
                        scope = scope,
                        text = body,
                        hits = prev?.hits ?: 1,
                        updatedAt = prev?.updatedAt ?: now,
                        ep = prev?.ep ?: "",
                        cat = prev?.cat ?: MemoryCategory.classify(body)
                    )
                )
            }
            MemoryBackup.snapshot(ctx, "memory")
            saveAll(ctx, trim(out, now))
            return out.size
        }
    }

    fun exportJson(ctx: Context): String {
        val arr = JSONArray()
        for (e in load(ctx)) {
            val o = JSONObject()
            o.put("scope", e.scope)
            o.put("text", e.text)
            o.put("hits", e.hits)
            o.put("level", e.level)
            o.put("updatedAt", e.updatedAt)
            o.put("cat", e.cat)
            arr.put(o)
        }
        val root = JSONObject()
        root.put("app", "WhaleHand")
        root.put("version", 2)
        root.put("device", "${Build.MODEL} / Android ${Build.VERSION.RELEASE}")
        root.put("updated", System.currentTimeMillis())
        root.put("entries", arr)
        return root.toString(2)
    }

    fun exportMarkdown(ctx: Context): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val list = load(ctx)
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
        val body = if (list.isEmpty()) {
            "（空）"
        } else {
            list.joinToString("\n") { e ->
                val scopeTag = if (e.scope == SCOPE_GLOBAL) "通用" else e.scope
                "- ${levelTag(e.level)} [$scopeTag] [${catLabel(ctx, e.cat)}] ${e.text}"
            }
        }
        return "# WhaleHand 设备记忆\n" +
            "\n" +
            "- 设备：${Build.MODEL} / Android ${Build.VERSION.RELEASE}\n" +
            "- 导出时间：$stamp\n" +
            "- 条数：${list.size}\n" +
            "\n" +
            body + "\n"
    }

    fun importJson(ctx: Context, raw: String, mode: Int): Int {
        val incoming = ArrayList<Entry>()
        val root = runCatching { JSONObject(raw) }.getOrNull()

        if (root != null && root.has("entries")) {
            val arr = root.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optString("text").trim()
                if (t.length < 2) continue
                incoming.add(
                    Entry(
                        scope = o.optString("scope", SCOPE_GLOBAL).ifBlank { SCOPE_GLOBAL },
                        text = t.take(TEXT_LIMIT),
                        hits = o.optInt("hits", 1).coerceIn(1, MAX_HITS),
                        updatedAt = System.currentTimeMillis(),
                        ep = "",
                        cat = o.optString("cat").ifBlank { MemoryCategory.classify(t) }
                    )
                )
            }
        } else {
            val text = root?.optString("memory").orEmpty().ifBlank { raw }
            for (line in text.lines()) {
                var t = line.trim().trimStart('-', '•').trim()
                var hits = 1
                if (t.startsWith("[已验证]")) {
                    hits = 3
                    t = t.removePrefix("[已验证]").trim()
                } else if (t.startsWith("[观察]")) {
                    hits = 2
                    t = t.removePrefix("[观察]").trim()
                } else if (t.startsWith("[假设]")) {
                    hits = 1
                    t = t.removePrefix("[假设]").trim()
                }
                if (t.length >= 2) {
                    incoming.add(
                        Entry(
                            SCOPE_GLOBAL,
                            t.take(TEXT_LIMIT),
                            hits,
                            System.currentTimeMillis(),
                            "",
                            MemoryCategory.classify(t)
                        )
                    )
                }
            }
        }

        if (incoming.isEmpty()) return 0

        synchronized(lock) {
            val now = System.currentTimeMillis()
            MemoryBackup.snapshot(ctx, "memory")
            if (mode == IMPORT_REPLACE) {
                saveAll(ctx, trim(incoming, now))
                return incoming.size
            }
            val list = load(ctx).toMutableList()
            var added = 0
            for (e in incoming) {
                val key = norm(e.text)
                val idx = list.indexOfFirst { it.scope == e.scope && norm(it.text) == key }
                if (idx >= 0) {
                    val old = list[idx]
                    if (mode == IMPORT_MERGE && e.hits > old.hits) {
                        list[idx] = old.copy(hits = e.hits, updatedAt = now)
                        added++
                    }
                } else {
                    list.add(e.copy(updatedAt = now))
                    added++
                }
            }
            saveAll(ctx, trim(list, now))
            return added
        }
    }

    private fun trim(list: List<Entry>, now: Long): List<Entry> {
        val alive = list.filter { e -> e.hits >= 2 || now - e.updatedAt < FORGET_MS }
        if (alive.size <= MAX_ENTRIES) return alive
        return alive
            .sortedWith(compareByDescending<Entry> { it.hits }.thenByDescending { it.updatedAt })
            .take(MAX_ENTRIES)
    }

    private fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            var c = ch
            if (c.code in 0xFF01..0xFF5E) c = (c.code - 0xFEE0).toChar()
            if (c.isWhitespace()) continue
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    private fun bigrams(s: String): Set<String> {
        if (s.isEmpty()) return emptySet()
        if (s.length < 2) return setOf(s)
        val out = HashSet<String>(s.length)
        for (i in 0 until s.length - 1) out.add(s.substring(i, i + 2))
        return out
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var inter = 0
        for (x in a) if (b.contains(x)) inter++
        val union = a.size + b.size - inter
        return if (union <= 0) 0.0 else inter.toDouble() / union
    }
}
