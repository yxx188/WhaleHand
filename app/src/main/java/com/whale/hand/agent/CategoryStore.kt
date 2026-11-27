package com.whale.hand.agent

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一条记忆分类：内置种子，或 AI / 人工新建的分类。
 * id 是稳定 id（种子是英文常量，新建分类生成 c_xxx），改名不会改变 id。
 */
data class MemoryCategoryItem(
    val id: String,
    val name: String,
    val desc: String,
    val builtin: Boolean,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * 分类表：filesDir/categories.json（JSON 数组）。
 *
 * 规则：
 * - 首次使用写入 5 个内置种子（builtin=true / status=official）；内置分类不改名、不删除
 * - AI 在案例学习时提议的新分类先记「候选」，同一个候选第二次被案例命中才转正
 * - 非内置分类封顶 20 个，满了以后 AI 只能选现有分类
 * - 合并 / 删除会批量改 memory.jsonl 和 cases.json 的 cat，改前先备份
 */
object CategoryStore {

    const val STATUS_CANDIDATE = "candidate"
    const val STATUS_OFFICIAL = "official"
    const val MAX_CATEGORIES = 20

    private const val FILE_NAME = "categories.json"
    private const val PREF = "whale_category"
    private const val KEY_LAST_CASE = "last_case_count"
    private const val TAG = "CategoryStore"
    private const val NAME_LIMIT = 6

    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, FILE_NAME)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    // ---------------- 读写 ----------------

    private fun parse(o: JSONObject?): MemoryCategoryItem? {
        if (o == null) return null
        val id = o.optString("id").trim()
        if (id.isEmpty()) return null
        val builtin = o.optBoolean("builtin", false)
        val createdAt = o.optLong("createdAt", 0L)
        return MemoryCategoryItem(
            id = id,
            name = o.optString("name").trim().ifEmpty { id },
            desc = o.optString("desc"),
            builtin = builtin,
            status = o.optString("status").ifBlank {
                if (builtin) STATUS_OFFICIAL else STATUS_CANDIDATE
            },
            createdAt = createdAt,
            updatedAt = o.optLong("updatedAt", createdAt)
        )
    }

    private fun rawList(ctx: Context): List<MemoryCategoryItem> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            val out = ArrayList<MemoryCategoryItem>(arr.length())
            for (i in 0 until arr.length()) {
                val item = parse(arr.optJSONObject(i)) ?: continue
                out.add(item)
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<MemoryCategoryItem>) {
        runCatching {
            val arr = JSONArray()
            for (item in list) {
                arr.put(JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("desc", item.desc)
                    put("builtin", item.builtin)
                    put("status", item.status)
                    put("createdAt", item.createdAt)
                    put("updatedAt", item.updatedAt)
                })
            }
            file(ctx).writeText(arr.toString(2))
        }
    }

    /** 内置分类按契约顺序排前面，新增分类按创建时间排后面 */
    private fun sorted(list: List<MemoryCategoryItem>): List<MemoryCategoryItem> {
        val seedOrder = MemoryCategory.SEEDS.map { it.id }
        return list.sortedWith(
            compareBy<MemoryCategoryItem> {
                val idx = seedOrder.indexOf(it.id)
                if (it.builtin && idx >= 0) idx else 100
            }.thenBy { it.createdAt }.thenBy { it.id }
        )
    }

    /** 首次使用写入 5 个内置种子；已有分类表时什么都不做 */
    fun ensureSeed(ctx: Context) {
        synchronized(lock) {
            if (rawList(ctx).isNotEmpty()) return
            val now = System.currentTimeMillis()
            val seeds = MemoryCategory.SEEDS.mapIndexed { i, s ->
                MemoryCategoryItem(
                    id = s.id,
                    name = s.name,
                    desc = s.desc,
                    builtin = true,
                    status = STATUS_OFFICIAL,
                    createdAt = now + i,
                    updatedAt = now + i
                )
            }
            save(ctx, seeds)
        }
    }

    fun list(ctx: Context): List<MemoryCategoryItem> = synchronized(lock) {
        ensureSeed(ctx)
        sorted(rawList(ctx))
    }

    fun find(ctx: Context, id: String): MemoryCategoryItem? {
        val key = id.trim()
        if (key.isEmpty()) return null
        return list(ctx).firstOrNull { it.id == key }
    }

    fun findByName(ctx: Context, name: String): MemoryCategoryItem? {
        val t = name.trim()
        if (t.isEmpty()) return null
        val n = norm(t)
        return list(ctx).firstOrNull { it.id == t || norm(it.name) == n }
    }

    // ---------------- 写 ----------------

    /**
     * 新建分类。official=true 是人工新建，false 是 AI 候选。
     * - 名字清洗（去空白/标点、截 6 字）后和已有分类归一化相等 → 直接返回已有分类
     * - 非内置分类已满 20 个 → 返回 null
     */
    fun add(
        ctx: Context,
        name: String,
        desc: String,
        official: Boolean = false
    ): MemoryCategoryItem? = synchronized(lock) {
        ensureSeed(ctx)
        val clean = cleanName(name) ?: return@synchronized null
        val list = rawList(ctx).toMutableList()
        val key = norm(clean)
        val existing = list.firstOrNull { norm(it.name) == key }
        if (existing != null) return@synchronized existing
        if (list.count { !it.builtin } >= MAX_CATEGORIES) {
            Log.d(TAG, "分类已满（$MAX_CATEGORIES 个），建议整理")
            return@synchronized null
        }
        val now = System.currentTimeMillis()
        val item = MemoryCategoryItem(
            id = newId(list, now),
            name = clean,
            desc = cleanDesc(desc),
            builtin = false,
            status = if (official) STATUS_OFFICIAL else STATUS_CANDIDATE,
            createdAt = now,
            updatedAt = now
        )
        list.add(item)
        save(ctx, list)
        item
    }

    /** 候选分类转正（同一个候选被第二张案例命中时调用） */
    fun promote(ctx: Context, id: String): Boolean = synchronized(lock) {
        ensureSeed(ctx)
        val list = rawList(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return@synchronized false
        val item = list[idx]
        if (item.status == STATUS_OFFICIAL) return@synchronized true
        list[idx] = item.copy(status = STATUS_OFFICIAL, updatedAt = System.currentTimeMillis())
        save(ctx, list)
        true
    }

    /**
     * 改名。cat 里存的是稳定 id，改名不用改记忆 / 案例的引用，只改分类表的 name。
     * 内置种子也可以改名（规则分类器仍然认它的英文 id）。
     */
    fun rename(ctx: Context, id: String, newName: String): Boolean = synchronized(lock) {
        ensureSeed(ctx)
        val clean = cleanName(newName) ?: return@synchronized false
        val list = rawList(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return@synchronized false
        val old = list[idx]
        val key = norm(clean)
        if (list.any { it.id != id && norm(it.name) == key }) return@synchronized false
        MemoryBackup.snapshot(ctx, "categories")
        list[idx] = old.copy(name = clean, updatedAt = System.currentTimeMillis())
        save(ctx, list)
        true
    }

    /**
     * 把 fromId 合并进 toId：先备份，再批量改 memory.jsonl / cases.json 的 cat，
     * 最后从分类表里删掉 fromId（被合并方可以是内置种子，条目会跟着走）。
     */
    fun merge(ctx: Context, fromId: String, toId: String): Boolean = synchronized(lock) {
        ensureSeed(ctx)
        if (fromId == toId) return@synchronized false
        val list = rawList(ctx).toMutableList()
        val fromIdx = list.indexOfFirst { it.id == fromId }
        val toIdx = list.indexOfFirst { it.id == toId }
        if (fromIdx < 0 || toIdx < 0) return@synchronized false
        MemoryBackup.snapshot(ctx, "memory")
        MemoryBackup.snapshot(ctx, "cases")
        val memOk = rewriteMemoryCat(ctx, fromId, toId)
        val caseOk = rewriteCasesCat(ctx, fromId, toId)
        if (!memOk || !caseOk) return@synchronized false
        list.removeAt(fromIdx)
        val newToIdx = list.indexOfFirst { it.id == toId }
        if (newToIdx >= 0) {
            list[newToIdx] = list[newToIdx].copy(updatedAt = System.currentTimeMillis())
        }
        save(ctx, list)
        true
    }

    /** 删除分类：它下面的记忆/案例落回「其他」。内置分类不能删。 */
    fun delete(ctx: Context, id: String): Boolean = synchronized(lock) {
        ensureSeed(ctx)
        val list = rawList(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return@synchronized false
        if (list[idx].builtin) return@synchronized false
        MemoryBackup.snapshot(ctx, "categories")
        MemoryBackup.snapshot(ctx, "memory")
        MemoryBackup.snapshot(ctx, "cases")
        val memOk = rewriteMemoryCat(ctx, id, MemoryCategory.MISC)
        val caseOk = rewriteCasesCat(ctx, id, MemoryCategory.MISC)
        if (!memOk || !caseOk) return@synchronized false
        list.removeAt(idx)
        save(ctx, list)
        true
    }

    // ---------------- 统计 / 提示 ----------------

    /** 该分类下的记忆条数 + 案例张数 */
    fun usageCount(ctx: Context, id: String): Int {
        val key = id.trim()
        if (key.isEmpty()) return 0
        var n = 0
        runCatching {
            n += MemoryStore.load(ctx).count { it.cat == key }
        }
        n += runCatching { countCasesByCat(ctx, key) }.getOrDefault(0)
        return n
    }

    /** 候选分类个数 */
    fun candidateCount(ctx: Context): Int = list(ctx).count { it.status == STATUS_CANDIDATE }

    /**
     * 是否建议整理分类：候选 ≥3，或距上次整理后新增案例 ≥10。
     * 记忆中心只用来显示小提示，不自动跑模型。
     */
    fun shouldSuggestOrganize(ctx: Context): Boolean {
        if (candidateCount(ctx) >= 3) return true
        val last = prefs(ctx).getInt(KEY_LAST_CASE, 0)
        return caseTotal(ctx) - last >= 10
    }

    /** 记下当前案例数，作为「上次整理」的基准 */
    fun clearOrganizeHint(ctx: Context) {
        prefs(ctx).edit().putInt(KEY_LAST_CASE, caseTotal(ctx)).apply()
    }

    // ---------------- 内部工具 ----------------

    private fun countCasesByCat(ctx: Context, cat: String): Int {
        val f = File(ctx.filesDir, "cases.json")
        if (!f.exists()) return 0
        return runCatching {
            val arr = JSONArray(f.readText())
            var n = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("cat") == cat) n++
            }
            n
        }.getOrDefault(0)
    }

    private fun caseTotal(ctx: Context): Int {
        val f = File(ctx.filesDir, "cases.json")
        if (!f.exists()) return 0
        return runCatching { JSONArray(f.readText()).length() }.getOrDefault(0)
    }

    /** 把 memory.jsonl 里 cat=fromId 的条目改成 toId，其余字段原样保留 */
    private fun rewriteMemoryCat(ctx: Context, fromId: String, toId: String): Boolean {
        val f = File(ctx.filesDir, "memory.jsonl")
        if (!f.exists()) return true
        return runCatching {
            val sb = StringBuilder()
            f.forEachLine { line ->
                val t = line.trim()
                if (t.isEmpty()) return@forEachLine
                val o = runCatching { JSONObject(t) }.getOrNull()
                if (o != null && o.optString("cat") == fromId) {
                    o.put("cat", toId)
                }
                sb.append(o?.toString() ?: t).append('\n')
            }
            f.writeText(sb.toString())
            true
        }.getOrDefault(false)
    }

    /** 把 cases.json 里 cat=fromId 的卡改成 toId */
    private fun rewriteCasesCat(ctx: Context, fromId: String, toId: String): Boolean {
        val f = File(ctx.filesDir, "cases.json")
        if (!f.exists()) return true
        return runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("cat") == fromId) o.put("cat", toId)
            }
            f.writeText(arr.toString(2))
            true
        }.getOrDefault(false)
    }

    /** 分类名清洗：去空白和标点，最多 6 个字 */
    private fun cleanName(raw: String): String? {
        val sb = StringBuilder()
        for (ch in raw.trim()) {
            if (ch.isWhitespace()) continue
            if (ch.isLetterOrDigit()) sb.append(ch)
            if (sb.length >= NAME_LIMIT) break
        }
        val name = sb.toString()
        return name.ifEmpty { null }
    }

    private fun cleanDesc(raw: String): String =
        raw.trim().replace('\n', ' ').trim().take(40)

    private fun newId(list: List<MemoryCategoryItem>, now: Long): String {
        var id = "c_" + now
        var n = 0
        while (list.any { it.id == id }) {
            n++
            id = "c_" + now + "_" + n
        }
        return id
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
}
