package com.whale.hand.devtools

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class PackageEditorActivity : AppCompatActivity() {

    private lateinit var etPkgId: EditText
    private lateinit var etAppPkg: EditText
    private lateinit var etPageId: EditText
    private lateinit var etPageName: EditText
    private lateinit var editor: ImageBoxEditorView
    private lateinit var boxList: LinearLayout
    private lateinit var breadcrumbTv: TextView
    private lateinit var appStatusTv: TextView
    private var currentBmp: Bitmap? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        thread(name = "pkg-pick") {
            val bmp = loadScaled(uri, 1080)
            runOnUiThread {
                if (bmp == null) {
                    toastMsg("图片读取失败")
                } else {
                    currentBmp?.let { if (it !== bmp) it.recycle() }
                    currentBmp = bmp
                    editor.setImage(bmp)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "包体编辑器")
        breadcrumbTv = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF00BFA5.toInt())
            setPadding(0, DevUi.dp(this@PackageEditorActivity, 2), 0, DevUi.dp(this@PackageEditorActivity, 4))
        }
        root.addView(breadcrumbTv)
        DevUi.text(this, root, "选截图 → 拖框选可交互区域 → 标注 → 保存页面。保存后自动生成参考图和导航边。", 12f)

        etPkgId = EditText(this)
        etAppPkg = EditText(this)
        appStatusTv = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF9E9E9E.toInt())
            setPadding(0, DevUi.dp(this@PackageEditorActivity, 2), 0, DevUi.dp(this@PackageEditorActivity, 4))
        }
        root.addView(appStatusTv)

        DevUi.section(this, root, "页面")
        etPageId = EditText(this)
        etPageName = EditText(this).apply { hint = "页面名称，如 首页 / 推荐页（也是页面 id 和导航目标）" }
        root.addView(etPageName)

        DevUi.button(this, root, "选择界面截图（相册）") { pickImage.launch("image/*") }
        DevUi.button(this, root, "清除当前截图") { clearImage() }
        DevUi.button(this, root, "进入抓取模式（悬浮窗截目标 App）") { enterCaptureMode() }
        DevUi.button(this, root, "取消抓取模式") {
            PackageEditSession.cancel()
            com.whale.hand.service.OverlayManager.exitToolMode()
            toastMsg("已取消抓取模式")
        }
        DevUi.button(this, root, "返回上级页面") { goBackLevel() }
        DevUi.button(this, root, "自动提取可交互区域") { autoExtract() }

        editor = ImageBoxEditorView(this)
        val h = (resources.displayMetrics.heightPixels * 0.45f).toInt()
        root.addView(editor, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h))

        DevUi.section(this, root, "可交互区域")
        boxList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(boxList)

        DevUi.button(this, root, "保存页面") { savePage() }
        DevUi.button(this, root, "审查自动复原结果") { showAutoReview() }
        DevUi.button(this, root, "查看拼装总览") { showPackageOverview() }
        DevUi.button(this, root, "导出包体（zip）") { exportPackage() }

        editor.onBoxDrawn = { rel -> askAnnotation(rel) }
        editor.onBoxTapped = { index -> showEditDialog(index) }

        restoreForm()
        bindFormPersist()
        refreshBreadcrumb()
        refreshAppStatus()
    }

    private val formPrefs by lazy {
        getSharedPreferences("whale_pkg_editor", MODE_PRIVATE)
    }

    private fun bindFormPersist() {
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = saveForm()
        }
        etPkgId.addTextChangedListener(watcher)
        etAppPkg.addTextChangedListener(watcher)
        etPageId.addTextChangedListener(watcher)
        etPageName.addTextChangedListener(watcher)
    }

    private fun saveForm() {
        formPrefs.edit()
            .putString("pkgId", etPkgId.text.toString())
            .putString("appPkg", etAppPkg.text.toString())
            .putString("pageId", etPageId.text.toString())
            .putString("pageName", etPageName.text.toString())
            .apply()
    }

    private fun restoreForm() {
        etPkgId.setText(formPrefs.getString("pkgId", "bili-basic"))
        etAppPkg.setText(formPrefs.getString("appPkg", ""))
        etPageId.setText(formPrefs.getString("pageId", ""))
        etPageName.setText(formPrefs.getString("pageName", ""))
    }

    private fun askAnnotation(rel: RectF) {
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(DevUi.dp(this@PackageEditorActivity, 20), DevUi.dp(this@PackageEditorActivity, 8), DevUi.dp(this@PackageEditorActivity, 20), 0)
        }
        val etLabel = EditText(this).apply { hint = "元素名称（如 推荐 / 搜索框）——点它会去「推荐」页" }
        val etKind = EditText(this).apply { hint = "类型：tap / scroll / input"; setText("tap") }
        val etNote = EditText(this).apply { hint = "备注（可空：容易误触 / 会弹登录框…）" }
        ll.addView(etLabel)
        ll.addView(etKind)
        ll.addView(etNote)
        AlertDialog.Builder(this)
            .setTitle("标注框选区域")
            .setView(ll)
            .setPositiveButton("添加") { _, _ ->
                val label = etLabel.text.toString().trim()
                if (label.isEmpty()) {
                    toastMsg("名称不能为空")
                    return@setPositiveButton
                }
                val kind = etKind.text.toString().trim().ifBlank { "tap" }
                editor.addBox(rel, label, kind, label, etNote.text.toString().trim())
                renderBoxList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun renderBoxList() {
        boxList.removeAllViews()
        val boxes = editor.boxes()
        if (boxes.isEmpty()) {
            DevUi.text(this, boxList, "（还没框选）", 12f)
            return
        }
        for ((i, b) in boxes.withIndex()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    DevUi.dp(this@PackageEditorActivity, 10),
                    DevUi.dp(this@PackageEditorActivity, 8),
                    DevUi.dp(this@PackageEditorActivity, 10),
                    DevUi.dp(this@PackageEditorActivity, 8)
                )
                setBackgroundResource(com.whale.hand.R.drawable.bg_drawer_item)
                isClickable = true
                isFocusable = true
                setOnClickListener { showEditDialog(i) }
            }
            val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val tv = TextView(this).apply {
                text = (i + 1).toString() + ". " + b.label + " [" + b.kind + "]" +
                    (if (b.dynamic) "  ⟳ 动态区" else if (b.target.isNotBlank()) " → " + b.target else "")
                textSize = 13f
                if (b.dynamic) setTextColor(0xFFFFA726.toInt())
            }
            titleRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val detail = TextView(this).apply {
                text = "详情"
                textSize = 13f
                setTextColor(0xFF00BFA5.toInt())
                setPadding(DevUi.dp(this@PackageEditorActivity, 8), 0, DevUi.dp(this@PackageEditorActivity, 8), 0)
                isClickable = true
                setOnClickListener { showBoxDetail(i) }
            }
            titleRow.addView(detail)
            val del = TextView(this).apply {
                text = "删除"
                textSize = 13f
                setTextColor(0xFFFF5252.toInt())
                isClickable = true
                setOnClickListener {
                    editor.removeBox(i)
                    renderBoxList()
                }
            }
            titleRow.addView(del)
            card.addView(titleRow)
            if (b.dynamic || b.note.isNotBlank()) {
                val noteTv = TextView(this).apply {
                    text = if (b.dynamic) "\u27F3 动态内容区：刷新会变，固化结构不固化内容" + (if (b.desc.isNotBlank()) "（" + b.desc + "）" else "") else "备注：" + b.note
                    textSize = 11f
                    setTextColor(0xFF9E9E9E.toInt())
                    setPadding(0, DevUi.dp(this@PackageEditorActivity, 2), 0, 0)
                }
                card.addView(noteTv)
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = DevUi.dp(this@PackageEditorActivity, 6)
            boxList.addView(card, lp)
        }
    }

    private fun showEditDialog(index: Int) {
        val boxes = editor.boxes()
        if (index !in boxes.indices) return
        val b = boxes[index]
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                DevUi.dp(this@PackageEditorActivity, 20),
                DevUi.dp(this@PackageEditorActivity, 8),
                DevUi.dp(this@PackageEditorActivity, 20),
                0
            )
        }
        val etLabel = EditText(this).apply { hint = "元素名称（= 目标页名）"; setText(b.label) }
        val etKind = EditText(this).apply { hint = "类型 tap / scroll / input"; setText(b.kind) }
        val etNote = EditText(this).apply { hint = "备注（可空）"; setText(b.note) }
        ll.addView(etLabel)
        ll.addView(etKind)
        ll.addView(etNote)
        AlertDialog.Builder(this)
            .setTitle("编辑区域 " + (index + 1))
            .setView(ll)
            .setPositiveButton("保存") { _, _ ->
                b.label = etLabel.text.toString().trim().ifBlank { b.label }
                b.kind = etKind.text.toString().trim().ifBlank { b.kind }
                b.target = b.label
                b.note = etNote.text.toString().trim()
                editor.invalidate()
                renderBoxList()
            }
            .setNeutralButton("删除") { _, _ ->
                editor.removeBox(index)
                renderBoxList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun savePage() {
        val pkgId = etPkgId.text.toString().trim()
        val appPkg = etAppPkg.text.toString().trim()
        val pageName = etPageName.text.toString().trim()
        if (pkgId.isEmpty() || appPkg.isEmpty()) { toastMsg("先抓取目标 App（自动识别应用）"); return }
        if (pageName.isEmpty()) { toastMsg("先填页面名称（如 首页），它同时是页面 id"); return }
        val pageId = pageName
        etPageId.setText(pageId)
        val bmp = currentBmp ?: run { toastMsg("先选界面截图"); return }
        val boxes = editor.boxes()
        if (boxes.isEmpty()) { toastMsg("至少框选一个区域"); return }
        if (appPkg.isEmpty()) { toastMsg("填应用包名（创建新包体时需要）"); return }
        thread(name = "pkg-save") {
            val draft = PageDraft(pkgId, appPkg, pageId, pageName, boxes.toList())
            val err = PageWriter.savePage(this, draft, bmp)
            com.whale.hand.agent.PackageStore.invalidateCache()
            com.whale.hand.agent.PageMatcher.invalidate()
            runOnUiThread {
                toastMsg(err ?: ("已保存页面 " + pageId))
                refreshBreadcrumb()
            }
        }
    }

    private fun showBoxDetail(index: Int) {
        val boxes = editor.boxes()
        if (index !in boxes.indices) return
        val b = boxes[index]
        val msg = StringBuilder()
            .appendLine("名称：" + b.label)
            .appendLine("类型：" + b.kind)
            .appendLine("目标页：" + b.target.ifBlank { "（未填）" })
            .appendLine("备注：" + b.note.ifBlank { "（无）" })
            .appendLine()
            .appendLine("「进入下一级」：先保存当前页面，再切到目标 App 手动点击进入，然后点悬浮条抓取。")
            .toString()
        AlertDialog.Builder(this)
            .setTitle("触发区 " + (index + 1) + " · " + b.label)
            .setMessage(msg)
            .setPositiveButton("编辑") { _, _ -> showEditDialog(index) }
            .setNeutralButton(if (b.target.isBlank()) "进入下一级（先填目标页）" else "进入下一级") { _, _ ->
                if (b.target.isBlank()) {
                    toastMsg("先在「编辑」里填目标页 id")
                } else {
                    goNextLevel(index)
                }
            }
            .setNegativeButton("删除") { _, _ ->
                editor.removeBox(index)
                renderBoxList()
            }
            .show()
    }

    private fun goNextLevel(index: Int) {
        val b = editor.boxes().getOrNull(index) ?: return
        val target = b.target.trim()
        if (target.isEmpty()) return
        val pkgId = etPkgId.text.toString().trim()
        val appPkg = etAppPkg.text.toString().trim()
        val pageId = etPageId.text.toString().trim()
        val pageName = etPageName.text.toString().trim()
        val bmp = currentBmp
        if (pkgId.isBlank() || appPkg.isBlank() || pageId.isBlank() || bmp == null) {
            toastMsg("进入下一级前，先填好包体 id / 应用包名 / 当前页面 id 并载入截图")
            return
        }
        val svc = com.whale.hand.service.AgentAccessibilityService.instance
        if (svc == null) {
            toastMsg("无障碍服务未开启")
            return
        }
        if (com.whale.hand.agent.TaskRunner.isRunning()) {
            toastMsg("任务运行中，先停止任务")
            return
        }
        thread(name = "pkg-goto-save") {
            val draft = PageDraft(pkgId, appPkg, pageId, pageName, editor.boxes().toList())
            val err = PageWriter.savePage(this, draft, bmp)
            if (err != null) {
                runOnUiThread { toastMsg("当前页面保存失败，未进入下一级：" + err) }
                return@thread
            }
            com.whale.hand.agent.PackageStore.invalidateCache()
            com.whale.hand.agent.PageMatcher.invalidate()
            pushPageStack(pageId)
            formPrefs.edit().putString("pendingPageId", target).apply()
            runOnUiThread {
                toastMsg("当前页面已保存。切到目标 App 手动点击进入，再点悬浮条「抓取」")
                enterCaptureMode()
            }
        }
    }

    private fun refreshAppStatus() {
        if (!::appStatusTv.isInitialized) return
        val app = etAppPkg.text?.toString()?.trim().orEmpty()
        appStatusTv.text = if (app.isBlank()) {
            "应用：（还没抓取，点「进入抓取模式」抓目标 App）"
        } else {
            "应用：" + app + "（包体 id 自动 = 包名）"
        }
    }

    private fun refreshBreadcrumb() {
        if (!::breadcrumbTv.isInitialized) return
        val stack = formPrefs.getString("pageStack", "").orEmpty()
            .split("|").filter { it.isNotBlank() }
        val cur = etPageId.text?.toString()?.trim().orEmpty()
        val all = if (cur.isNotBlank()) stack + cur else stack
        breadcrumbTv.text = if (all.isEmpty()) "页面：未命名" else "页面：" + all.joinToString(" › ")
    }

    private fun goBackLevel() {
        val stack = formPrefs.getString("pageStack", "").orEmpty()
            .split("|").filter { it.isNotBlank() }.toMutableList()
        if (stack.isEmpty()) {
            toastMsg("已经在根页面")
            return
        }
        val parent = stack.removeAt(stack.size - 1)
        formPrefs.edit().putString("pageStack", stack.joinToString("|")).apply()
        loadPageForEdit(parent)
    }

    private fun loadPageForEdit(pageId: String) {
        val pkgId = etPkgId.text.toString().trim()
        if (pkgId.isEmpty()) {
            toastMsg("包体 id 为空")
            return
        }
        thread(name = "pkg-load-page") {
            val pkg = com.whale.hand.agent.PackageStore.load(this, pkgId)
            val page = pkg?.pages?.get(pageId)
            if (page == null) {
                runOnUiThread { toastMsg("页面 " + pageId + " 不存在（可能还没保存）") }
                return@thread
            }
            val refFile = java.io.File(pkg.dir, page.refImage)
            val bmp = if (refFile.exists()) {
                runCatching { android.graphics.BitmapFactory.decodeFile(refFile.absolutePath) }.getOrNull()
            } else null
            runOnUiThread {
                if (bmp != null) {
                    currentBmp?.let { runCatching { it.recycle() } }
                    currentBmp = bmp
                    editor.setImage(bmp)
                }
                val drafts = page.features.map { f ->
                    val rect = if (f.bounds.size >= 4) {
                        android.graphics.RectF(f.bounds[0], f.bounds[1], f.bounds[2], f.bounds[3])
                    } else android.graphics.RectF()
                    val op = page.operations.firstOrNull { it.name == f.text }
                    BoxDraft(rect, f.text, f.type, op?.goTo ?: "", f.note)
                }
                editor.setBoxes(drafts)
                etPageId.setText(page.id)
                etPageName.setText(page.name)
                renderBoxList()
                refreshBreadcrumb()
                toastMsg("已载入页面：" + page.name)
            }
        }
    }

    private fun pushPageStack(pageId: String) {
        val old = formPrefs.getString("pageStack", "").orEmpty()
        val parts = old.split("|").filter { it.isNotBlank() }.toMutableList()
        parts.add(pageId)
        formPrefs.edit().putString("pageStack", parts.joinToString("|")).apply()
    }

    private fun showAutoReview() {
        val boxes = editor.boxes()
        if (boxes.isEmpty()) {
            toastMsg("还没有积木，先抓取+自动提取")
            return
        }
        val statics = boxes.filter { !it.dynamic }
        val dynamics = boxes.filter { it.dynamic }
        val sb = StringBuilder()
        sb.appendLine("自动复原结果（可修改）：")
        sb.appendLine()
        sb.appendLine("【静态结构（固化）】" + statics.size + " 块")
        for (b in statics) sb.appendLine("  · " + b.label + " [" + b.kind + "]")
        sb.appendLine()
        sb.appendLine("【动态内容区（只记结构）】" + dynamics.size + " 个")
        for (b in dynamics) sb.appendLine("  ⟳ " + (b.desc.ifBlank { "列表" }) + "（刷新会变）")
        sb.appendLine()
        sb.appendLine("提示：动态区不会被当成页面固定内容；静态块会参与页面匹配。")
        AlertDialog.Builder(this)
            .setTitle("审查自动复原")
            .setMessage(sb.toString())
            .setPositiveButton("确认") { _, _ -> toastMsg("已确认，可继续补标注/保存") }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showPackageOverview() {
        val pkgId = etPkgId.text.toString().trim()
        if (pkgId.isEmpty()) {
            toastMsg("先填包体 id")
            return
        }
        thread(name = "pkg-overview") {
            val pkg = com.whale.hand.agent.PackageStore.load(this, pkgId)
            runOnUiThread {
                if (pkg == null) {
                    toastMsg("包体还不存在，先保存页面")
                    return@runOnUiThread
                }
                val sb = StringBuilder()
                sb.appendLine("包体：" + pkg.name + "（" + pkg.appPackage + "）")
                sb.appendLine("页面 " + pkg.pages.size + " · 导航边 " + pkg.edges.size + " · targets " + pkg.targets.size)
                sb.appendLine()
                sb.appendLine("【页面 / 积木】")
                for (p in pkg.pages.values) {
                    sb.appendLine("· " + p.id + " / " + p.name)
                    for (f in p.features) {
                        sb.appendLine("   - " + f.type + " 「" + f.text + "」" +
                            (if (f.note.isNotBlank()) "  备注：" + f.note else ""))
                    }
                    for (op in p.operations) {
                        sb.appendLine("   ⇒ " + op.name + "（" + op.type + "）→ " + op.goTo)
                    }
                }
                sb.appendLine()
                sb.appendLine("【导航边】")
                if (pkg.edges.isEmpty()) {
                    sb.appendLine("（还没有：给积木填「跳转目标页」会自动生成）")
                } else {
                    for (e2 in pkg.edges) {
                        sb.appendLine("· " + e2.from + " -[" + e2.type + " " + e2.text + "]-> " + e2.to)
                    }
                }
                AlertDialog.Builder(this)
                    .setTitle("包体拼装总览")
                    .setMessage(sb.toString())
                    .setPositiveButton("关闭", null)
                    .show()
            }
        }
    }

    private fun exportPackage() {
        val pkgId = etPkgId.text.toString().trim()
        if (pkgId.isEmpty()) { toastMsg("先填包体 id"); return }
        thread(name = "pkg-export") {
            val msg = PageWriter.exportPackage(this, pkgId)
            runOnUiThread { toastMsg(msg) }
        }
    }

    private fun clearImage() {
        currentBmp?.let { runCatching { it.recycle() } }
        currentBmp = null
        editor.clearAll()
        renderBoxList()
        toastMsg("已清除截图和框选")
    }

    private fun saveCaptureRaw(jpeg: ByteArray, tree: String, pkg: String, pageName: String) {
        thread(name = "pkg-capture-save") {
            runCatching {
                val base = getExternalFilesDir("package_capture") ?: return@runCatching
                val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                val dir = java.io.File(base, ts)
                dir.mkdirs()
                java.io.File(dir, "screenshot.jpg").writeBytes(jpeg)
                java.io.File(dir, "dump.txt").writeText(tree)
                val meta = org.json.JSONObject().apply {
                    put("package", pkg)
                    put("time", ts)
                    put("pageName", pageName)
                    put("dumpChars", tree.length)
                    put("boxes", editor.boxes().size)
                }
                java.io.File(dir, "meta.json").writeText(meta.toString(2))
            }
        }
    }

    private fun enterCaptureMode() {
        val svc = com.whale.hand.service.AgentAccessibilityService.instance
        if (svc == null) {
            toastMsg("无障碍服务未开启")
            return
        }
        if (com.whale.hand.agent.TaskRunner.isRunning()) {
            toastMsg("任务正在运行，先停止任务再进抓取模式")
            return
        }
        if (!PackageEditSession.requestCapture()) {
            toastMsg("已有抓取会话在进行")
            return
        }
        com.whale.hand.service.OverlayManager.onToolButton = {
            thread(name = "pkg-capture") {
                val ok = PackageEditSession.captureNow(svc)
                if (ok) {
                    com.whale.hand.service.OverlayManager.updateToolMode("已抓取 · 正在返回编辑器…", "回编辑器")
                    Thread.sleep(700)
                    openEditor()
                } else {
                    com.whale.hand.service.OverlayManager.updateToolMode("抓取失败 · 再点一次", "抓取")
                }
            }
        }
        com.whale.hand.service.OverlayManager.showToolMode("包体编辑 · 切到目标 App 后点抓取", "抓取")
        toastMsg("已切到抓取模式：切到目标 App，点悬浮条「抓取」")
        finish()
    }

    private fun openEditor() {
        val intent = android.content.Intent().apply {
            setClassName(packageName, "com.whale.hand.devtools.PackageEditorActivity")
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(intent) }
    }

    override fun onResume() {
        super.onResume()
        com.whale.hand.service.OverlayManager.exitToolMode()
        if (PackageEditSession.state == PackageEditSession.State.CAPTURING) {
            PackageEditSession.cancel()
        }
        val consumed = PackageEditSession.consume() ?: return
        val (jpeg, tree) = consumed
        val bmp = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
        if (bmp == null) {
            toastMsg("截图解码失败")
            return
        }
        currentBmp?.let { if (it !== bmp) runCatching { it.recycle() } }
        currentBmp = bmp
        editor.setImage(bmp)
        renderBoxList()
        saveCaptureRaw(jpeg, tree, PackageEditSession.capturedPackage, etPageName.text?.toString()?.trim().orEmpty())
        if (tree.isNotBlank()) autoExtract(tree)
        val captured = PackageEditSession.capturedPackage
        if (captured.isNotBlank()) {
            etAppPkg.setText(captured)
            etPkgId.setText(captured)
            formPrefs.edit().putString("appPkg", captured).apply()
            refreshAppStatus()
        }
        val pending = formPrefs.getString("pendingPageId", "").orEmpty()
        if (pending.isNotBlank()) {
            etPageId.setText(pending)
            etPageName.setText(pending)
            formPrefs.edit().putString("pendingPageId", "").apply()
        }
        toastMsg("已载入目标界面截图")
    }

    private fun autoExtract(treeOverride: String? = null) {
        val svc = com.whale.hand.service.AgentAccessibilityService.instance
        if (svc == null) {
            toastMsg("无障碍服务未开启")
            return
        }
        if (currentBmp == null) {
            toastMsg("先抓取目标界面截图（或从相册选图），再自动提取")
            return
        }
        val tree = treeOverride ?: runCatching { svc.dumpTree() }.getOrDefault("")
        if (tree.isBlank()) {
            toastMsg("dump 为空，当前界面可能读不到")
            return
        }
        editor.clearBoxes()
        val dm = svc.resources.displayMetrics
        val sw = dm.widthPixels.toFloat()
        val sh = dm.heightPixels.toFloat()
        val rx = Regex("""#(\d+) \[(TAP|TEXT|INPUT)\] text="([^"]*)" center=\((\d+),(\d+)\) size=(\d+)x(\d+)""")
        data class Extracted(
            val rel: RectF,
            val label: String,
            val kind: String,
            val cy: Float,
            val w: Float,
            val h: Float
        )
        val list = ArrayList<Extracted>()
        for (m in rx.findAll(tree)) {
            val kindRaw = m.groupValues[2]
            if (kindRaw == "TEXT") continue
            val label = m.groupValues[3].trim()
            val cx = m.groupValues[4].toFloat()
            val cy = m.groupValues[5].toFloat()
            val w = m.groupValues[6].toFloat()
            val h = m.groupValues[7].toFloat()
            if (w <= 0f || h <= 0f) continue
            if (w * h > sw * sh * 0.85f) continue
            val rel = RectF(
                ((cx - w / 2f) / sw).coerceIn(0f, 1f),
                ((cy - h / 2f) / sh).coerceIn(0f, 1f),
                ((cx + w / 2f) / sw).coerceIn(0f, 1f),
                ((cy + h / 2f) / sh).coerceIn(0f, 1f)
            )
            val kind = if (kindRaw == "INPUT") "input" else "tap"
            list.add(Extracted(rel, label, kind, cy, w, h))
        }
        val totalInteractive = list.size

        fun bandOf(cy: Float): Int = when {
            cy < sh * 0.15f -> 0
            cy > sh * 0.85f -> 2
            else -> 1
        }

        val dynamicMerged = ArrayList<RectF>()
        val dynamicIndices = HashSet<Int>()
        val middle = list.withIndex().filter { bandOf(it.value.cy) == 1 }
        val groups = ArrayList<MutableList<IndexedValue<Extracted>>>()
        for (e in middle) {
            val g = groups.firstOrNull { grp ->
                val r0 = grp[0].value
                Math.abs(r0.w - e.value.w) < r0.w * 0.3f && Math.abs(r0.h - e.value.h) < r0.h * 0.3f
            }
            if (g != null) g.add(e) else groups.add(mutableListOf(e))
        }
        for (g in groups) {
            if (g.size < 5) continue
            var l = 1f; var t = 1f; var r = 0f; var b = 0f
            for (e in g) {
                l = minOf(l, e.value.rel.left); t = minOf(t, e.value.rel.top)
                r = maxOf(r, e.value.rel.right); b = maxOf(b, e.value.rel.bottom)
                dynamicIndices.add(e.index)
            }
            dynamicMerged.add(RectF(l, t, r, b))
        }

        for (e in list.withIndex()) {
            if (e.index in dynamicIndices) continue
            if (e.value.label.isEmpty()) {
                val name = "按钮@" + (e.value.rel.centerX() * sw).toInt() + "," + (e.value.rel.centerY() * sh).toInt()
                editor.addBox(e.value.rel, name, e.value.kind, "")
            } else {
                editor.addBox(e.value.rel, e.value.label.take(20), e.value.kind, e.value.label.take(20))
            }
            if (editor.boxes().size >= 60) break
        }
        for (d in dynamicMerged) {
            editor.addBox(d, "动态列表", "list", "", "刷新会变，只记结构", true, "视频/内容卡片列表")
        }
        renderBoxList()
        val pct = if (totalInteractive > 0) (editor.boxes().size) * 100 / totalInteractive else 0
        toastMsg("复原 " + editor.boxes().size + " 块（静态 " + (list.size - dynamicIndices.size) + " / 动态区 " + dynamicMerged.size + "，可交互 " + totalInteractive + "）")
    }

    private fun loadScaled(uri: Uri, maxSide: Int): Bitmap? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
            val real = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, real) }
        }.getOrNull()
    }

    private fun toastMsg(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}