package com.whale.hand.agent

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.whale.hand.BuildConfig
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupBundle {

    const val KIND = "whalehand-whbak"
    const val FORMAT = 2

    private val FIXED_FILES = listOf("memory.jsonl", "cases.json", "skills.json", "categories.json")
    private val DIRS = listOf("episodes", "episodes_trash", "tasklogs", "chats")
    private val PREFS = listOf(
        "whale_config", "whale_models", "whale_chat",
        "whale_config_extra", "app_rules", "whale_category"
    )
    private const val AUTO_DIR = "whbak_auto"

    private const val IMPORT_STAGE_PREFIX = ".import_stage_"
    private const val IMPORT_BACKUP_PREFIX = ".import_backup_"
    private const val IMPORT_PLAN_MARK = "moved.txt"
    private const val IMPORT_PREFS_BACKUP = "prefs_backup.json"
    private const val IMPORT_COMMIT_MARK = "commit.ok"
    private val IMPORT_LOCK = Any()

    data class Snapshot(
        val memory: Int,
        val cases: Int,
        val skills: Int,
        val sessions: Int,
        val episodes: Int
    ) {
        fun text(): String = "记忆 " + memory + " · 案例 " + cases + " · 技能 " + skills +
            " · 会话 " + sessions + " · 过程记录 " + episodes
    }

    data class ExportResult(
        val ok: Boolean,
        val message: String,
        val bytes: Long = 0L,
        val hasPlaintextKey: Boolean = false
    )

    data class ImportResult(val ok: Boolean, val message: String, val needRestart: Boolean = false)

    fun defaultFileName(ctx: Context): String {
        val tag = if (ctx.packageName.endsWith(".dev")) "WhaleHandDev" else "WhaleHand"
        return tag + "_v" + BuildConfig.VERSION_NAME + "_" + stamp("yyyyMMdd_HHmm") + ".whbak"
    }

    fun summary(ctx: Context): Snapshot {
        val fd = ctx.filesDir
        return Snapshot(
            memory = countLines(File(fd, "memory.jsonl")),
            cases = jsonArrayLen(File(fd, "cases.json")),
            skills = jsonArrayLen(File(fd, "skills.json")),
            sessions = jsonArrayLen(File(fd, "chats/index.json")),
            episodes = File(fd, "episodes").listFiles()?.count { it.isFile } ?: 0
        )
    }

    fun export(ctx: Context, uri: Uri, password: String, sanitize: Boolean): ExportResult {
        val work = File(ctx.cacheDir, "whbak_export_" + System.currentTimeMillis())
        return try {
            work.mkdirs()
            val zip = buildZip(ctx, File(work, "bundle.zip"), password, sanitize)
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(zip).use { it.copyTo(out) }
            } ?: return ExportResult(false, "打不开输出文件")
            val plaintextKey = password.isEmpty() && !sanitize && includesKeys(ctx)
            ExportResult(
                true,
                "已导出 " + (zip.length() / 1024) + " KB",
                zip.length(),
                plaintextKey
            )
        } catch (e: Exception) {
            ExportResult(false, "导出失败：" + (e.message ?: e.javaClass.simpleName))
        } finally {
            runCatching { work.deleteRecursively() }
        }
    }

    private fun buildZip(ctx: Context, target: File, password: String, sanitize: Boolean): File {
        val stage = File(target.parentFile, ".stage_" + System.currentTimeMillis())
        try {
            val filesStage = File(stage, "files")
            filesStage.mkdirs()
            FIXED_FILES.forEach { name ->
                val src = File(ctx.filesDir, name)
                if (src.isFile) src.copyTo(File(filesStage, name), overwrite = true)
            }
            DIRS.forEach { name ->
                val src = File(ctx.filesDir, name)
                if (src.isDirectory) copyDir(src, File(filesStage, name))
            }
            File(stage, "prefs.json").writeText(buildPrefsJson(ctx, sanitize), Charsets.UTF_8)

            val snap = summary(ctx)
            val manifest = buildManifest(ctx, stage, snap, password.isNotEmpty(), sanitize)
            File(stage, "manifest.json").writeText(manifest.toString(2), Charsets.UTF_8)

            val rels = ArrayList<String>()
            stage.walkTopDown().forEach { f ->
                if (f.isFile) {
                    rels.add(f.relativeTo(stage).path.replace(File.separatorChar, '/'))
                }
            }
            rels.sort()

            if (target.exists()) target.delete()
            val zf = if (password.isEmpty()) ZipFile(target) else ZipFile(target, password.toCharArray())
            for (rel in rels) {
                val params = ZipParameters()
                params.compressionMethod = CompressionMethod.DEFLATE
                params.fileNameInZip = rel
                if (password.isNotEmpty()) {
                    params.isEncryptFiles = true
                    params.encryptionMethod = EncryptionMethod.AES
                    params.aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
                zf.addFile(File(stage, rel), params)
            }
            return target
        } finally {
            runCatching { stage.deleteRecursively() }
        }
    }

    private fun buildManifest(
        ctx: Context,
        stage: File,
        snap: Snapshot,
        encrypted: Boolean,
        sanitize: Boolean
    ): JSONObject {
        val o = JSONObject()
        o.put("kind", KIND)
        o.put("format", FORMAT)
        o.put("exportedAt", stamp("yyyy-MM-dd HH:mm:ss"))
        o.put("package", ctx.packageName)
        o.put("versionName", BuildConfig.VERSION_NAME)
        o.put("versionCode", BuildConfig.VERSION_CODE)
        o.put("encrypted", encrypted)
        o.put("includesKeys", !sanitize && includesKeys(ctx))

        val files = JSONArray()
        stage.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = f.relativeTo(stage).path.replace(File.separatorChar, '/')
                if (rel != "manifest.json") {
                    val item = JSONObject()
                    item.put("path", rel)
                    item.put("size", f.length())
                    item.put("sha256", sha256(f))
                    files.put(item)
                }
            }
        }
        o.put("files", files)
        o.put(
            "manifestSig",
            manifestSignature(files, ctx.packageName, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        )

        val prefs = JSONArray()
        PREFS.forEach { prefs.put(it) }
        o.put("prefs", prefs)

        val sum = JSONObject()
        sum.put("memory", snap.memory)
        sum.put("cases", snap.cases)
        sum.put("skills", snap.skills)
        sum.put("sessions", snap.sessions)
        sum.put("episodes", snap.episodes)
        o.put("summary", sum)
        return o
    }

    private fun buildPrefsJson(ctx: Context, sanitize: Boolean): String {
        val root = JSONObject()
        for (name in PREFS) {
            val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
            val obj = JSONObject()
            for ((k, v) in sp.all) {
                var value: Any? = v
                if (sanitize) value = sanitizePref(name, k, v)
                obj.put(k, encodePref(value))
            }
            root.put(name, obj)
        }
        return root.toString()
    }

    private fun encodePref(v: Any?): JSONObject {
        val o = JSONObject()
        when (v) {
            is Boolean -> { o.put("t", "b"); o.put("v", v) }
            is Int -> { o.put("t", "i"); o.put("v", v) }
            is Long -> { o.put("t", "l"); o.put("v", v) }
            is Float -> { o.put("t", "f"); o.put("v", v.toDouble()) }
            is String -> { o.put("t", "s"); o.put("v", v) }
            is Set<*> -> {
                val arr = JSONArray()
                v.forEach { if (it != null) arr.put(it.toString()) }
                o.put("t", "ss")
                o.put("v", arr)
            }
            else -> { o.put("t", "s"); o.put("v", v?.toString() ?: "") }
        }
        return o
    }

    private fun sanitizePref(name: String, key: String, v: Any?): Any? {
        if (v !is String) return v
        if (name == "whale_config" && (key == "api_key" || key == "vision_key")) return ""
        if (name == "whale_models" && key == "profiles") {
            return runCatching {
                val arr = JSONArray(v)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i)
                    if (item != null && item.has("apiKey")) item.put("apiKey", "")
                }
                arr.toString()
            }.getOrDefault(v)
        }
        return v
    }

    private fun includesKeys(ctx: Context): Boolean {
        val cfg = ctx.getSharedPreferences("whale_config", Context.MODE_PRIVATE)
        if (cfg.getString("api_key", "").orEmpty().isNotBlank()) return true
        if (cfg.getString("vision_key", "").orEmpty().isNotBlank()) return true
        val models = ctx.getSharedPreferences("whale_models", Context.MODE_PRIVATE)
        val raw = models.getString("profiles", "").orEmpty()
        if (raw.isNotBlank()) {
            val arr = runCatching { JSONArray(raw) }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val k = arr.optJSONObject(i)?.optString("apiKey", "").orEmpty()
                    if (k.isNotBlank()) return true
                }
            }
        }
        return false
    }

    private fun manifestSignature(
        files: JSONArray,
        packageName: String,
        versionName: String,
        versionCode: Int
    ): String = sha256(versionName + "|" + versionCode + "|" + packageName + "|" + canonicalJson(files))

    private fun canonicalJson(v: Any?): String = when (v) {
        null -> "null"
        is JSONObject -> {
            val keys = v.keys().asSequence().toList().sorted()
            keys.joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canonicalJson(v.opt(k)) }
        }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { i -> canonicalJson(v.opt(i)) }
        is String -> JSONObject.quote(v)
        is Boolean -> v.toString()
        is Number -> v.toString()
        else -> JSONObject.quote(v.toString())
    }

    fun import(ctx: Context, uri: Uri, password: String): ImportResult =
        synchronized(IMPORT_LOCK) { doImport(ctx, uri, password) }

    private fun doImport(ctx: Context, uri: Uri, password: String): ImportResult {
        val work = File(ctx.cacheDir, "whbak_import_" + System.currentTimeMillis())
        return try {
            recoverInterruptedImport(ctx)
            work.mkdirs()
            val local = File(work, "bundle.zip")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(local).use { input.copyTo(it) }
            } ?: return ImportResult(false, "读取文件失败")

            val probe = runCatching { ZipFile(local) }.getOrElse {
                return ImportResult(false, "不是有效的 zip 包：" + (it.message ?: ""))
            }
            val encrypted = probe.isEncrypted
            if (encrypted && password.isBlank()) {
                return ImportResult(false, "这份包设了密码，请先输入密码")
            }
            val zf = if (encrypted) ZipFile(local, password.toCharArray()) else probe

            val extract = File(work, "extract")
            extract.mkdirs()
            try {
                zf.extractAll(extract.absolutePath)
            } catch (e: ZipException) {
                val wrong = e.type == ZipException.Type.WRONG_PASSWORD
                return ImportResult(false, if (wrong) "密码不对" else "解包失败：" + (e.message ?: ""))
            }

            val mf = File(extract, "manifest.json")
            if (!mf.isFile) return ImportResult(false, "包里没有 manifest.json，可能不是整包备份")
            val manifest = runCatching { JSONObject(mf.readText(Charsets.UTF_8)) }.getOrElse {
                return ImportResult(false, "manifest 格式不对")
            }
            if (manifest.optString("kind") != KIND) {
                return ImportResult(false, "不是 WhaleHand 的整包备份")
            }
            val format = manifest.optInt("format", 1)
            if (format > FORMAT) {
                return ImportResult(false, "这份包来自更新版本的 App，当前版本解不开")
            }

            val files = manifest.optJSONArray("files")
            if (files == null || files.length() == 0) {
                return ImportResult(false, "包不完整：manifest 里没有文件清单")
            }
            if (format >= 2) {
                val sig = manifest.optString("manifestSig", "")
                if (sig.isBlank()) {
                    return ImportResult(false, "包不完整：manifest 缺少自校验签名")
                }
                val expected = manifestSignature(
                    files,
                    manifest.optString("package", ""),
                    manifest.optString("versionName", ""),
                    manifest.optInt("versionCode", 0)
                )
                if (!sig.equals(expected, ignoreCase = true)) {
                    return ImportResult(false, "manifest 自校验失败：包可能被篡改或损坏")
                }
            }
            for (i in 0 until files.length()) {
                val entry = files.getJSONObject(i)
                val rel = entry.getString("path")
                val okPath = rel == "prefs.json" ||
                    (rel.startsWith("files/") && !rel.contains("..") && !rel.startsWith("/"))
                if (!okPath) return ImportResult(false, "包内路径不合法：" + rel)
                val f = File(extract, rel)
                if (!f.isFile) return ImportResult(false, "包不完整：缺少 " + rel)
                if (f.length() != entry.getLong("size")) return ImportResult(false, "包不完整：大小不符 " + rel)
                if (!sha256(f).equals(entry.getString("sha256"))) {
                    return ImportResult(false, "包已损坏：校验失败 " + rel)
                }
            }

            val auto = try {
                autoBackup(ctx)
            } catch (e: Exception) {
                return ImportResult(false, "导入前自动备份失败，已中止：" + (e.message ?: ""))
            }

            replaceData(ctx, extract, files)

            val after = summary(ctx)
            val fromPkg = manifest.optString("package", "")
            val pkgNote = if (fromPkg.isNotEmpty() && fromPkg != ctx.packageName) " · 来自 " + fromPkg else ""
            val keyNote = if (manifest.optBoolean("includesKeys", true)) "" else " · 不含 Key"
            val legacyNote = if (format < 2) " · 旧版包（无 manifest 自校验）" else ""
            ImportResult(
                true,
                "已还原：" + after.text() + "；导入前已自动备份 " + auto.name + pkgNote + keyNote + legacyNote,
                true
            )
        } catch (e: Exception) {
            ImportResult(false, "导入失败：" + (e.message ?: e.javaClass.simpleName))
        } finally {
            runCatching { work.deleteRecursively() }
        }
    }

    private fun autoBackup(ctx: Context): File {
        val dir = File(ctx.filesDir, AUTO_DIR)
        dir.mkdirs()
        val target = File(dir, "auto_" + stamp("yyyyMMdd_HHmmss") + ".zip")
        buildZip(ctx, target, "", false)
        val olds = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".zip") }
            ?.sortedByDescending { it.name } ?: emptyList()
        if (olds.size > 2) olds.drop(2).forEach { runCatching { it.delete() } }
        return target
    }

    private fun replaceData(ctx: Context, extract: File, files: JSONArray) {
        val fd = ctx.filesDir
        val names = FIXED_FILES + DIRS
        val stage = File(fd, IMPORT_STAGE_PREFIX + System.currentTimeMillis())
        val backup = File(fd, IMPORT_BACKUP_PREFIX + System.currentTimeMillis())
        val moved = HashSet<String>()
        val applied = HashSet<String>()
        var committed = false

        try {
            if (!stage.mkdirs()) throw IOException("创建临时目录失败")
            FIXED_FILES.forEach { name ->
                val src = File(extract, "files/" + name)
                if (src.isFile) src.copyTo(File(stage, name), overwrite = true)
            }
            DIRS.forEach { name ->
                val src = File(extract, "files/" + name)
                if (src.isDirectory) copyDir(src, File(stage, name))
            }
            verifyStage(stage, files)

            if (!backup.mkdirs()) throw IOException("创建回滚目录失败")
            for (name in names) {
                val cur = File(fd, name)
                if (!cur.exists()) continue
                if (!moveEntry(cur, File(backup, name))) {
                    throw IOException("备份原数据失败：" + name)
                }
                moved.add(name)
            }
            writeTextAtomic(File(backup, IMPORT_PLAN_MARK), moved.joinToString("\n"))

            for (name in names) {
                val staged = File(stage, name)
                if (!staged.exists()) continue
                if (!moveEntry(staged, File(fd, name))) {
                    throw IOException("写入新数据失败：" + name)
                }
                applied.add(name)
            }

            writeTextAtomic(File(backup, IMPORT_PREFS_BACKUP), buildPrefsJson(ctx, false))
            val prefsSnapshot = snapshotPrefs(ctx)
            try {
                applyPrefs(ctx, File(extract, "prefs.json"))
            } catch (e: Exception) {
                restorePrefs(ctx, prefsSnapshot)
                throw e
            }

            writeTextAtomic(File(backup, IMPORT_COMMIT_MARK), "1")
            committed = true
        } catch (e: Exception) {
            val ok = rollbackData(ctx, backup, names, moved, applied)
            if (!ok) {
                throw IOException(
                    "导入失败且自动回滚未完成；原数据保存在 " + backup.name +
                        "，请勿卸载应用。" + (e.message ?: e.javaClass.simpleName)
                )
            }
            throw IOException(e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { stage.deleteRecursively() }
            if (committed) runCatching { backup.deleteRecursively() }
        }
    }

    private fun verifyStage(stage: File, files: JSONArray) {
        val expected = HashMap<String, JSONObject>()
        for (i in 0 until files.length()) {
            val entry = files.optJSONObject(i) ?: continue
            val rel = entry.optString("path")
            if (rel.startsWith("files/")) expected[rel] = entry
        }
        for ((rel, entry) in expected) {
            val staged = File(stage, rel.removePrefix("files/"))
            if (!staged.isFile) throw IOException("校验失败：缺少 " + rel)
            if (staged.length() != entry.optLong("size")) throw IOException("校验失败：大小不符 " + rel)
            if (!sha256(staged).equals(entry.optString("sha256"))) {
                throw IOException("校验失败：哈希不符 " + rel)
            }
        }
        stage.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = "files/" + f.relativeTo(stage).path.replace(File.separatorChar, '/')
                if (!expected.containsKey(rel)) throw IOException("校验失败：清单外文件 " + rel)
            }
        }
    }

    private fun rollbackData(
        ctx: Context,
        backup: File,
        names: List<String>,
        moved: Set<String>,
        applied: Set<String>
    ): Boolean {
        var ok = true
        for (name in names) {
            val cur = File(ctx.filesDir, name)
            if (name in moved) {
                val saved = File(backup, name)
                if (saved.exists() && !moveEntry(saved, cur)) ok = false
            } else if (name in applied) {
                if (cur.exists() && !cur.deleteRecursively()) ok = false
            }
        }
        if (ok) runCatching { backup.deleteRecursively() }
        return ok
    }

    private fun recoverInterruptedImport(ctx: Context) {
        val fd = ctx.filesDir
        val names = FIXED_FILES + DIRS
        fd.listFiles()?.forEach { dir ->
            when {
                dir.name.startsWith(IMPORT_STAGE_PREFIX) -> runCatching { dir.deleteRecursively() }
                dir.name.startsWith(IMPORT_BACKUP_PREFIX) -> {
                    val committed = File(dir, IMPORT_COMMIT_MARK).isFile
                    if (!committed) {
                        val planFile = File(dir, IMPORT_PLAN_MARK)
                        val plan: Set<String>? = if (planFile.isFile) {
                            runCatching { planFile.readLines().filter { it.isNotBlank() }.toSet() }
                                .getOrDefault(emptySet())
                        } else {
                            null
                        }
                        for (name in names) {
                            val saved = File(dir, name)
                            val cur = File(fd, name)
                            if (saved.exists()) {
                                runCatching { moveEntry(saved, cur) }
                            } else if (plan != null && !plan.contains(name) && cur.exists()) {
                                runCatching { cur.deleteRecursively() }
                            }
                        }
                        val prefsBackup = File(dir, IMPORT_PREFS_BACKUP)
                        if (prefsBackup.isFile) runCatching { applyPrefs(ctx, prefsBackup) }
                    }
                    runCatching { dir.deleteRecursively() }
                }
            }
        }
        ctx.cacheDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("whbak_import_")) runCatching { f.deleteRecursively() }
        }
    }

    private fun moveEntry(src: File, dst: File): Boolean {
        if (!src.exists()) return false
        dst.parentFile?.mkdirs()
        if (dst.exists() && !dst.deleteRecursively()) return false
        if (src.renameTo(dst)) return true
        return runCatching {
            if (src.isDirectory) copyDir(src, dst) else src.copyTo(dst, overwrite = true)
            src.deleteRecursively()
        }.getOrDefault(false)
    }

    private fun writeTextAtomic(file: File, text: String) {
        val dir = file.parentFile ?: return
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            runCatching { tmp.delete() }
        }
    }

    private fun snapshotPrefs(ctx: Context): Map<String, Map<String, Any?>> {
        val out = HashMap<String, Map<String, Any?>>()
        for (name in PREFS) {
            val one = HashMap<String, Any?>()
            for ((k, v) in ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all) one[k] = v
            out[name] = one
        }
        return out
    }

    private fun restorePrefs(ctx: Context, snapshot: Map<String, Map<String, Any?>>) {
        for (name in PREFS) {
            val values = snapshot[name] ?: continue
            val editor = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            editor.clear()
            for ((key, v) in values) {
                when (v) {
                    is Boolean -> editor.putBoolean(key, v)
                    is Int -> editor.putInt(key, v)
                    is Long -> editor.putLong(key, v)
                    is Float -> editor.putFloat(key, v)
                    is String -> editor.putString(key, v)
                    is Set<*> -> editor.putStringSet(key, v.mapNotNull { it?.toString() }.toSet())
                }
            }
            if (!editor.commit()) throw IOException("恢复配置失败：" + name)
        }
    }

    private fun applyPrefs(ctx: Context, prefsFile: File) {
        if (!prefsFile.isFile) return
        val root = JSONObject(prefsFile.readText(Charsets.UTF_8))
        for (name in PREFS) {
            val obj = root.optJSONObject(name) ?: continue
            val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = sp.edit()
            editor.clear()
            for (key in obj.keys()) {
                val item = obj.optJSONObject(key) ?: continue
                when (item.optString("t")) {
                    "b" -> editor.putBoolean(key, item.optBoolean("v"))
                    "i" -> editor.putInt(key, item.optInt("v"))
                    "l" -> editor.putLong(key, item.optLong("v"))
                    "f" -> editor.putFloat(key, item.optDouble("v").toFloat())
                    "s" -> editor.putString(key, item.optString("v", ""))
                    "ss" -> {
                        val arr = item.optJSONArray("v") ?: JSONArray()
                        val set = LinkedHashSet<String>()
                        for (i in 0 until arr.length()) set.add(arr.optString(i, ""))
                        editor.putStringSet(key, set)
                    }
                }
            }
            if (!editor.commit()) throw IOException("写入配置失败：" + name)
        }
    }

    private fun countLines(f: File): Int {
        if (!f.isFile) return 0
        var n = 0
        f.bufferedReader().use { r -> while (r.readLine() != null) n++ }
        return n
    }

    private fun jsonArrayLen(f: File): Int {
        if (!f.isFile) return 0
        return runCatching { JSONArray(f.readText(Charsets.UTF_8)).length() }.getOrDefault(0)
    }

    private fun copyDir(src: File, dst: File) {
        dst.mkdirs()
        src.listFiles()?.forEach { f ->
            val target = File(dst, f.name)
            if (f.isDirectory) copyDir(f, target) else f.copyTo(target, overwrite = true)
        }
    }

    private fun sha256(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in digest) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        val sb = StringBuilder()
        for (b in md.digest()) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun stamp(pattern: String): String =
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
}
