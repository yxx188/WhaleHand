package com.whale.hand.chat

import android.content.Context
import android.util.Log
import com.whale.hand.agent.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChatMsg(
    val role: String,
    val text: String,
    val ts: Long = 0L,
    val task: String? = null,
    val reasoning: String? = null
)

object ChatStore {

    private const val MAX_MSGS = 200
    private const val MAX_SESSIONS = 20
    private const val TAG = "ChatStore"
    private const val PREF = "whale_chat"
    private const val KEY_CURRENT = "current_session"

    private val lock = Any()

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "chats")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun fileOf(ctx: Context, sid: String): File = File(dir(ctx), sid + ".jsonl")

    private fun indexFile(ctx: Context): File = File(dir(ctx), "index.json")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun newSessionId(): String = "c_" + System.currentTimeMillis()

    fun currentSessionId(ctx: Context): String? = synchronized(lock) {
        prefs(ctx).getString(KEY_CURRENT, "").orEmpty().takeIf { it.isNotBlank() }
    }

    fun setCurrentSession(ctx: Context, sid: String) {
        synchronized(lock) {
            prefs(ctx).edit().putString(KEY_CURRENT, sid).apply()
        }
    }

    fun append(ctx: Context, sid: String, msg: ChatMsg): Boolean = synchronized(lock) {
        runCatching {
            val ts = if (msg.ts > 0L) msg.ts else System.currentTimeMillis()
            val o = JSONObject()
            o.put("role", msg.role)
            o.put("text", msg.text)
            o.put("ts", ts)
            if (!msg.task.isNullOrBlank()) o.put("task", msg.task)
            if (!msg.reasoning.isNullOrBlank()) o.put("reasoning", msg.reasoning)
            if (appendLine(ctx, sid, o.toString() + "\n")) {
                trimFile(ctx, sid)
                touchIndex(ctx, sid, msg, ts)
                true
            } else {
                false
            }
        }.getOrElse {
            Log.e(TAG, "追加聊天记录失败：" + sid, it)
            false
        }
    }

    fun load(ctx: Context, sid: String): List<ChatMsg> = synchronized(lock) {
        val f = fileOf(ctx, sid)
        if (!f.exists()) return emptyList()
        val out = ArrayList<ChatMsg>()
        runCatching {
            f.forEachLine { line ->
                val t = line.trim()
                if (t.isEmpty()) return@forEachLine
                runCatching {
                    val o = JSONObject(t)
                    out.add(
                        ChatMsg(
                            role = o.optString("role", "assistant"),
                            text = o.optString("text", ""),
                            ts = o.optLong("ts", 0L),
                            task = o.optString("task", "").takeIf { it.isNotBlank() },
                            reasoning = o.optString("reasoning", "")
                                .replace("null", "").trim()
                                .takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.onFailure { Log.e(TAG, "读取聊天记录失败：" + sid, it) }
        out
    }

    private fun trimFile(ctx: Context, sid: String) {
        val f = fileOf(ctx, sid)
        if (!f.exists()) return
        runCatching {
            val lines = f.readLines().filter { it.isNotBlank() }
            if (lines.size <= MAX_MSGS) return
            if (!AtomicFile.writeText(f, lines.takeLast(MAX_MSGS).joinToString("\n") + "\n")) {
                Log.e(TAG, "裁剪聊天记录失败：" + sid)
            }
        }.onFailure { Log.e(TAG, "裁剪聊天记录失败：" + sid, it) }
    }

    fun sessions(ctx: Context): List<JSONObject> = synchronized(lock) {
        val f = indexFile(ctx)
        if (!f.exists()) return emptyList()
        runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.getOrElse {
            Log.e(TAG, "读取会话索引失败", it)
            emptyList()
        }
    }

    fun latestSession(ctx: Context): String? = synchronized(lock) {
        sessions(ctx).firstOrNull()?.optString("id")?.takeIf { it.isNotBlank() }
    }

    fun title(ctx: Context, sid: String): String = synchronized(lock) {
        sessions(ctx).firstOrNull { it.optString("id") == sid }
            ?.optString("title")
            .orEmpty()
            .ifBlank { "新对话" }
    }

    fun rename(ctx: Context, sid: String, newTitle: String) {
        val t = newTitle.trim().take(24)
        if (t.isEmpty()) return
        synchronized(lock) {
            runCatching {
                val list = sessions(ctx).toMutableList()
                val i = list.indexOfFirst { it.optString("id") == sid }
                if (i >= 0) {
                    list[i].put("title", t)
                    list[i].put("titleEdited", true)
                    writeIndex(ctx, list)
                }
            }.onFailure { Log.e(TAG, "重命名会话失败：" + sid, it) }
        }
    }

    fun delete(ctx: Context, sid: String) {
        synchronized(lock) {
            runCatching {
                val list = sessions(ctx).toMutableList()
                list.removeAll { it.optString("id") == sid }
                writeIndex(ctx, list)
                fileOf(ctx, sid).delete()
            }.onFailure { Log.e(TAG, "删除会话失败：" + sid, it) }
        }
    }

    fun clearAll(ctx: Context) {
        synchronized(lock) {
            runCatching { dir(ctx).listFiles()?.forEach { it.delete() } }
                .onFailure { Log.e(TAG, "清空聊天记录失败", it) }
        }
    }

    private fun writeIndex(ctx: Context, list: List<JSONObject>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            if (!AtomicFile.writeText(indexFile(ctx), arr.toString())) {
                Log.e(TAG, "会话索引写入失败，本次 " + list.size + " 个会话没落盘")
            }
        }.onFailure { Log.e(TAG, "会话索引序列化失败", it) }
    }

    private fun appendLine(ctx: Context, sid: String, line: String): Boolean {
        val f = fileOf(ctx, sid)
        val existing = try {
            if (f.exists()) f.readText() else ""
        } catch (e: Exception) {
            Log.e(TAG, "读取聊天记录失败：" + f.path, e)
            return false
        }
        return AtomicFile.writeText(f, existing + line)
    }

    private fun touchIndex(ctx: Context, sid: String, msg: ChatMsg, ts: Long) {
        runCatching {
            val list = sessions(ctx).toMutableList()
            val old = list.firstOrNull { it.optString("id") == sid }
            val oldTitle = old?.optString("title").orEmpty()
            val edited = old?.optBoolean("titleEdited", false) ?: false
            list.removeAll { it.optString("id") == sid }

            val entry = JSONObject()
            entry.put("id", sid)
            entry.put("title", if (edited || oldTitle.isNotBlank()) oldTitle.ifBlank { titleOf(msg) } else titleOf(msg))
            entry.put("titleEdited", edited)
            entry.put("updatedAt", ts)
            list.add(0, entry)

            while (list.size > MAX_SESSIONS) {
                val drop = list.removeAt(list.size - 1)
                runCatching { fileOf(ctx, drop.optString("id")).delete() }
            }
            writeIndex(ctx, list)
        }.onFailure { Log.e(TAG, "更新会话索引失败：" + sid, it) }
    }

    private fun titleOf(msg: ChatMsg): String {
        if (msg.role != "user") return "新对话"
        val t = msg.text.replace("\n", " ").trim()
        return if (t.length <= 12) t else t.substring(0, 12)
    }
}
