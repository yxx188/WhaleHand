package com.whale.hand.agent

import android.content.Context
import android.net.Uri
import android.util.Log
import net.lingala.zip4j.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object PackageStore {

    private const val TAG = "PackageStore"
    private const val FORMAT = 1

    data class Feature(
        val type: String,
        val text: String,
        val bounds: List<Float>,
        val note: String = "",
        val dynamic: Boolean = false,
        val desc: String = ""
    )

    data class Operation(
        val name: String,
        val type: String,
        val targetText: String,
        val goTo: String
    )

    data class Page(
        val id: String,
        val name: String,
        val pkg: String,
        val refImage: String,
        val ocrKeywords: List<String>,
        val features: List<Feature>,
        val operations: List<Operation>
    )

    data class NavEdge(val from: String, val type: String, val text: String, val to: String)

    data class Target(val keywords: List<String>, val page: String)

    data class WhPackage(
        val id: String,
        val name: String,
        val appPackage: String,
        val format: Int,
        val pages: Map<String, Page>,
        val edges: List<NavEdge>,
        val targets: List<Target>,
        val dir: File
    )

    fun packagesDir(ctx: Context): File {
        val d = File(ctx.filesDir, "packages")
        if (!d.exists()) d.mkdirs()
        return d
    }

    @Volatile
    private var cache: List<WhPackage>? = null

    fun invalidateCache() {
        cache = null
    }

    fun list(ctx: Context): List<WhPackage> {
        cache?.let { return it }
        val root = packagesDir(ctx)
        val kids = root.listFiles() ?: run {
            cache = emptyList()
            return emptyList()
        }
        val loaded = kids.filter { it.isDirectory }.mapNotNull { dir ->
            runCatching { loadDir(dir) }.getOrNull()
        }
        cache = loaded
        return loaded
    }

    fun forApp(ctx: Context, appPackage: String): WhPackage? =
        list(ctx).firstOrNull { it.appPackage == appPackage }

    fun import(ctx: Context, uri: Uri): String? {
        val root = packagesDir(ctx)
        val tmp = File(ctx.cacheDir, "pkg_import_${System.currentTimeMillis()}.whpkg")
        val stage = File(root, ".stage_${System.currentTimeMillis()}")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                tmp.outputStream().use { outs -> ins.copyTo(outs, 64 * 1024) }
            } ?: return "打不开这个文件"

            val zf = ZipFile(tmp)
            zf.extractAll(stage.absolutePath)

            if (!File(stage, "manifest.json").exists()) {
                val dirs = stage.listFiles()?.filter { it.isDirectory } ?: emptyList()
                if (dirs.size == 1 && File(dirs[0], "manifest.json").exists()) {
                    val inner = dirs[0]
                    inner.listFiles()?.forEach { it.renameTo(File(stage, it.name)) }
                    inner.delete()
                }
            }
            val manifest = File(stage, "manifest.json")
            if (!manifest.exists()) return "不是包体：缺 manifest.json"
            val obj = JSONObject(manifest.readText())
            val id = obj.optString("id").trim()
            val appPkg = obj.optString("appPackage").trim()
            val fmt = obj.optInt("format", 0)
            if (id.isEmpty()) return "manifest 缺 id"
            if (appPkg.isEmpty()) return "manifest 缺 appPackage"
            if (fmt != FORMAT) return "包体格式版本不支持（$fmt，当前 $FORMAT）"
            if (!File(stage, "pages").isDirectory) return "缺 pages/ 目录"
            if (!File(stage, "graph.json").exists()) return "缺 graph.json"

            val target = File(root, id)
            if (target.exists()) target.deleteRecursively()
            if (!stage.renameTo(target)) return "安装包体失败（重命名）"
            invalidateCache()
            Log.i(TAG, "import ok: $id ($appPkg)")
            null
        } catch (e: Exception) {
            Log.e(TAG, "import failed", e)
            "导入失败：${e.message}"
        } finally {
            runCatching { tmp.delete() }
            if (stage.exists()) runCatching { stage.deleteRecursively() }
        }
    }

    fun delete(ctx: Context, id: String): Boolean = runCatching {
        val ok = File(packagesDir(ctx), id).deleteRecursively()
        invalidateCache()
        ok
    }.getOrDefault(false)

    fun load(ctx: Context, id: String): WhPackage? =
        runCatching { loadDir(File(packagesDir(ctx), id)) }.getOrNull()

    private fun loadDir(dir: File): WhPackage {
        val manifest = JSONObject(File(dir, "manifest.json").readText())
        val id = manifest.optString("id", dir.name)
        val pages = HashMap<String, Page>()
        val pagesDir = File(dir, "pages")
        pagesDir.listFiles()?.filter { it.name.endsWith(".json") }?.forEach { f ->
            runCatching {
                val p = parsePage(JSONObject(f.readText()), f.nameWithoutExtension)
                pages[p.id] = p
            }.onFailure { Log.w(TAG, "skip page ${f.name}: ${it.message}") }
        }
        val edges = ArrayList<NavEdge>()
        runCatching {
            val g = JSONObject(File(dir, "graph.json").readText())
            val arr = g.optJSONArray("edges") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val action = e.optJSONObject("action") ?: JSONObject()
                edges.add(
                    NavEdge(
                        from = e.optString("from"),
                        type = action.optString("type"),
                        text = action.optString("text"),
                        to = e.optString("to")
                    )
                )
            }
        }.onFailure { Log.w(TAG, "graph parse failed: ${it.message}") }

        val targets = ArrayList<Target>()
        manifest.optJSONArray("targets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val kws = ArrayList<String>()
                t.optJSONArray("keywords")?.let { ka ->
                    for (j in 0 until ka.length()) {
                        val kw = ka.optString(j).trim()
                        if (kw.isNotEmpty()) kws.add(kw)
                    }
                }
                val pageId = t.optString("page").trim()
                if (kws.isNotEmpty() && pageId.isNotEmpty()) targets.add(Target(kws, pageId))
            }
        }

        return WhPackage(
            id = id,
            name = manifest.optString("name", id),
            appPackage = manifest.optString("appPackage"),
            format = manifest.optInt("format", 0),
            pages = pages,
            edges = edges,
            targets = targets,
            dir = dir
        )
    }

    private fun parsePage(obj: JSONObject, fallbackId: String): Page {
        val features = ArrayList<Feature>()
        obj.optJSONArray("features")?.let { arr ->
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val b = ArrayList<Float>()
                f.optJSONArray("bounds")?.let { ba ->
                    for (j in 0 until ba.length()) b.add(ba.optDouble(j, 0.0).toFloat())
                }
                features.add(
                    Feature(
                        type = f.optString("type"),
                        text = f.optString("text"),
                        bounds = b,
                        note = f.optString("note"),
                        dynamic = f.optBoolean("dynamic", false),
                        desc = f.optString("desc")
                    )
                )
            }
        }
        val ops = ArrayList<Operation>()
        obj.optJSONArray("operations")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val act = o.optJSONObject("action") ?: JSONObject()
                ops.add(
                    Operation(
                        name = o.optString("name"),
                        type = act.optString("type"),
                        targetText = act.optString("text"),
                        goTo = o.optString("goTo")
                    )
                )
            }
        }
        val kw = ArrayList<String>()
        obj.optJSONArray("ocrKeywords")?.let { arr ->
            for (i in 0 until arr.length()) kw.add(arr.optString(i))
        }
        return Page(
            id = obj.optString("id", fallbackId),
            name = obj.optString("name", fallbackId),
            pkg = obj.optString("pkg"),
            refImage = obj.optString("refImage"),
            ocrKeywords = kw,
            features = features,
            operations = ops
        )
    }
}