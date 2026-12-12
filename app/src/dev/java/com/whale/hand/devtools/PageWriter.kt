package com.whale.hand.devtools

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

object PageWriter {

    private const val REF_WIDTH = 360
    private const val JPEG_QUALITY = 85

    fun savePage(ctx: Context, draft: PageDraft, screenshot: Bitmap): String? {
        if (draft.pkgId.isBlank()) return "包体 id 为空"
        if (draft.pageId.isBlank()) return "页面 id 为空"
        if (draft.appPackage.isBlank()) return "应用包名为空"
        if (draft.boxes.isEmpty()) return "至少框选一个区域"
        return runCatching {
            val dir = File(ctx.filesDir, "packages/" + draft.pkgId)
            File(dir, "pages").mkdirs()
            File(dir, "refs").mkdirs()

            val w = REF_WIDTH
            val h = (w.toFloat() * screenshot.height / screenshot.width).toInt().coerceAtLeast(1)
            val ref = Bitmap.createScaledBitmap(screenshot, w, h, true)
            FileOutputStream(File(dir, "refs/" + draft.pageId + ".jpg")).use {
                ref.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
            }
            if (ref !== screenshot) ref.recycle()

            val features = JSONArray()
            val operations = JSONArray()
            val keywords = JSONArray()
            for (b in draft.boxes) {
                features.put(JSONObject().apply {
                    put("type", b.kind)
                    put("text", b.label)
                    if (b.note.isNotBlank()) put("note", b.note)
                    if (b.dynamic) {
                        put("dynamic", true)
                        if (b.desc.isNotBlank()) put("desc", b.desc)
                    }
                    put("bounds", JSONArray().apply {
                        put(b.rel.left.toDouble())
                        put(b.rel.top.toDouble())
                        put(b.rel.right.toDouble())
                        put(b.rel.bottom.toDouble())
                    })
                })
                if (b.target.isNotBlank()) {
                    operations.put(JSONObject().apply {
                        put("name", b.label)
                        put("action", JSONObject().apply {
                            put("type", b.kind)
                            put("text", b.label)
                        })
                        put("goTo", b.target)
                    })
                }
                if (keywords.length() < 5 && b.label.isNotBlank()) keywords.put(b.label)
            }
            val page = JSONObject().apply {
                put("id", draft.pageId)
                put("name", draft.pageName.ifBlank { draft.pageId })
                put("refImage", "refs/" + draft.pageId + ".jpg")
                put("pkg", draft.appPackage)
                put("ocrKeywords", keywords)
                put("features", features)
                put("operations", operations)
            }
            File(dir, "pages/" + draft.pageId + ".json").writeText(page.toString(2))

            val mf = File(dir, "manifest.json")
            val meta = if (mf.exists()) {
                runCatching { JSONObject(mf.readText()) }.getOrDefault(JSONObject())
            } else JSONObject()
            if (!meta.has("id")) meta.put("id", draft.pkgId)
            if (meta.optString("name").isBlank()) meta.put("name", draft.pkgId)
            if (meta.optString("appPackage").isBlank()) meta.put("appPackage", draft.appPackage)
            if (!meta.has("format")) meta.put("format", 1)
            val targets = meta.optJSONArray("targets") ?: JSONArray()
            var has = false
            for (i in 0 until targets.length()) {
                if (targets.optJSONObject(i)?.optString("page") == draft.pageId) {
                    has = true
                    break
                }
            }
            if (!has) {
                targets.put(JSONObject().apply {
                    put("keywords", JSONArray().apply {
                        put(draft.pageName.ifBlank { draft.pageId })
                        put(draft.pageId)
                    })
                    put("page", draft.pageId)
                })
            }
            meta.put("targets", targets)
            mf.writeText(meta.toString(2))

            val gf = File(dir, "graph.json")
            val graph = if (gf.exists()) {
                runCatching { JSONObject(gf.readText()) }.getOrDefault(JSONObject())
            } else JSONObject()
            val nodes = graph.optJSONArray("nodes") ?: JSONArray()
            val edges = graph.optJSONArray("edges") ?: JSONArray()
            fun hasNode(id: String): Boolean {
                for (i in 0 until nodes.length()) if (nodes.optString(i) == id) return true
                return false
            }
            if (!hasNode(draft.pageId)) nodes.put(draft.pageId)
            for (b in draft.boxes) {
                if (b.target.isBlank()) continue
                if (!hasNode(b.target)) nodes.put(b.target)
                var exists = false
                for (i in 0 until edges.length()) {
                    val e = edges.optJSONObject(i) ?: continue
                    val act = e.optJSONObject("action") ?: JSONObject()
                    if (e.optString("from") == draft.pageId && act.optString("text") == b.label && e.optString("to") == b.target) {
                        exists = true
                        break
                    }
                }
                if (!exists) {
                    edges.put(JSONObject().apply {
                        put("from", draft.pageId)
                        put("action", JSONObject().apply {
                            put("type", b.kind)
                            put("text", b.label)
                        })
                        put("to", b.target)
                    })
                }
            }
            graph.put("nodes", nodes)
            graph.put("edges", edges)
            gf.writeText(graph.toString(2))
            null
        }.getOrElse { "保存失败：" + (it.message ?: it.javaClass.simpleName) }
    }

    fun exportPackage(ctx: Context, pkgId: String): String {
        if (pkgId.isBlank()) return "包体 id 为空"
        return runCatching {
            val src = File(ctx.filesDir, "packages/" + pkgId)
            if (!src.exists()) return "包体目录不存在，先保存页面"
            val outDir = File(ctx.getExternalFilesDir(null), "export").apply { mkdirs() }
            val out = File(outDir, pkgId + ".whpkg")
            if (out.exists()) out.delete()
            val zf = net.lingala.zip4j.ZipFile(out)
            val basePath = src.absolutePath
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.absolutePath.substring(basePath.length + 1).replace('\\', '/')
                val params = net.lingala.zip4j.model.ZipParameters().apply {
                    fileNameInZip = rel
                }
                zf.addFile(f, params)
            }
            "已导出：" + out.absolutePath
        }.getOrElse { "导出失败：" + (it.message ?: it.javaClass.simpleName) }
    }
}