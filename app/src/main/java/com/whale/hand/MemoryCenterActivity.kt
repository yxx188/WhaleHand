package com.whale.hand

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.AppRules
import com.whale.hand.agent.BackupItem
import com.whale.hand.agent.CategoryStore
import com.whale.hand.agent.EpisodeRecorder
import com.whale.hand.agent.ExperienceStore
import com.whale.hand.agent.LlmClient
import com.whale.hand.agent.MemoryBackup
import com.whale.hand.agent.MemoryCategory
import com.whale.hand.agent.MemoryCategoryItem
import com.whale.hand.agent.MemoryStore
import com.whale.hand.agent.Skill
import com.whale.hand.agent.SkillStore
import com.whale.hand.databinding.ActivityMemoryCenterBinding
import com.whale.hand.databinding.ItemCaseBinding
import com.whale.hand.databinding.ItemEpisodeBinding
import com.whale.hand.databinding.ItemMemoryBinding
import com.whale.hand.databinding.ItemSheetRowBinding
import com.whale.hand.databinding.ItemSkillBinding
import com.whale.hand.databinding.SheetBackupBinding
import com.whale.hand.databinding.SheetCaseItemBinding
import com.whale.hand.databinding.SheetCategoriesBinding
import com.whale.hand.databinding.SheetCleanupBinding
import com.whale.hand.databinding.SheetEpisodeDetailBinding
import com.whale.hand.databinding.SheetInjectBinding
import com.whale.hand.databinding.SheetMemoryItemBinding
import com.whale.hand.databinding.SheetMoreBinding
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 记忆中心：长期记忆 / 案例卡 / 技能库 / 过程记录 四个页签。
 * 长期记忆按分类分组；分类由内置种子 + AI 随案例生长。
 * 所有读盘在子线程，改完整页刷新；写操作内部自动备份。
 */
class MemoryCenterActivity : AppCompatActivity() {

    companion object {
        private const val PAGE = 40
        private const val TAB_MEMORY = 0
        private const val TAB_CASE = 1
        private const val TAB_SKILL = 2
        private const val TAB_EPISODE = 3
    }

    private lateinit var binding: ActivityMemoryCenterBinding

    private var tab = TAB_MEMORY
    private var grouped = true
    private var search = ""
    private var filterCat = "all"
    private var filterLevel = "all"
    private var filterApp = "all"
    private var filterEp = "all"
    private var shown = PAGE
    private var loadSeq = 0

    private val appLabelCache = HashMap<String, String>()

    private var categories: List<MemoryCategoryItem> = emptyList()
    private var memory: List<MemoryStore.Entry> = emptyList()
    private var cases: List<ExperienceStore.CaseCard> = emptyList()
    private var skills: List<Skill> = emptyList()
    private var episodes: List<EpisodeRecorder.EpisodeSummary> = emptyList()

    // ---------------- 导出 / 导入 ----------------

    private val exportJsonLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(MemoryStore.exportJson(this).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { toast("已导出 JSON") }
                .onFailure { toast("导出失败：" + it.message) }
        }

    private val exportMdLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(MemoryStore.exportMarkdown(this).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { toast("已导出 Markdown") }
                .onFailure { toast("导出失败：" + it.message) }
        }

    private val exportEpisodeLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            thread(name = "whale-export") {
                val ok = runCatching {
                    val text = EpisodeRecorder.exportAllText(applicationContext)
                    contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                        ?: error("无法打开输出流")
                }.isSuccess
                runOnUiThread { toast(if (ok) "已导出过程记录" else "导出失败") }
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            val text = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) toast("读取文件失败") else askImportMode(text)
        }

    // ---------------- 生命周期 ----------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMemoryCenterBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnMore.setOnClickListener { v -> haptic(v); showMoreSheet() }
        binding.btnAdd.setOnClickListener { v ->
            haptic(v)
            if (tab == TAB_MEMORY) showMemorySheet(null) else toast("这个页签不支持手工新建")
        }
        binding.tvTabMemory.setOnClickListener { v -> haptic(v); switchTab(TAB_MEMORY) }
        binding.tvTabCases.setOnClickListener { v -> haptic(v); switchTab(TAB_CASE) }
        binding.tvTabSkills.setOnClickListener { v -> haptic(v); switchTab(TAB_SKILL) }
        binding.tvTabEpisodes.setOnClickListener { v -> haptic(v); switchTab(TAB_EPISODE) }
        binding.btnLoadMore.setOnClickListener {
            shown += PAGE
            renderList()
        }
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                search = s?.toString()?.trim().orEmpty()
                shown = PAGE
                renderList()
            }
        })
        binding.tvAppFilter.setOnClickListener { v -> haptic(v); showAppFilterDialog() }
    }

    override fun onResume() {
        super.onResume()
        reloadAll()
    }

    private fun reloadAll() {
        val seq = ++loadSeq
        val app = applicationContext
        thread(name = "whale-memory") {
            val cats = runCatching { CategoryStore.list(app) }.getOrDefault(emptyList())
            val mem = runCatching { MemoryStore.load(app) }.getOrDefault(emptyList())
            val cas = runCatching { ExperienceStore.list(app) }.getOrDefault(emptyList())
            val ski = runCatching { SkillStore.list(app) }.getOrDefault(emptyList())
            val eps = runCatching { EpisodeRecorder.list(app) }.getOrDefault(emptyList())
            runOnUiThread {
                if (seq != loadSeq || isFinishing) return@runOnUiThread
                categories = cats
                memory = mem
                cases = cas
                skills = ski
                episodes = eps
                renderStats()
                renderTabs()
                renderFilters()
                renderList()
            }
        }
    }

    private fun switchTab(index: Int) {
        if (tab == index) return
        tab = index
        search = ""
        binding.etSearch.setText("")
        filterCat = "all"
        filterLevel = "all"
        filterApp = "all"
        filterEp = "all"
        shown = PAGE
        renderTabs()
        renderFilters()
        renderList()
    }

    // ---------------- 顶部：统计 / 页签 / 筛选 ----------------

    private fun renderStats() {
        binding.tvStatMemory.text = memory.size.toString()
        binding.tvStatCases.text = cases.size.toString()
        binding.tvStatSkills.text = skills.size.toString()
        binding.tvStatEpisodes.text = episodes.size.toString()
    }

    private fun renderTabs() {
        val tabs = arrayOf(
            binding.tvTabMemory to "长期记忆",
            binding.tvTabCases to "案例卡",
            binding.tvTabSkills to "技能库",
            binding.tvTabEpisodes to "过程记录"
        )
        for (i in tabs.indices) {
            val tv = tabs[i].first
            if (i == tab) {
                tv.setTextColor(color(R.color.accent))
                tv.background = ContextCompat.getDrawable(this, R.drawable.bg_selected)
            } else {
                tv.setTextColor(color(R.color.text_secondary))
                tv.background = null
            }
        }
        binding.btnAdd.visibility = if (tab == TAB_MEMORY) View.VISIBLE else View.GONE
        binding.tvFooter.text = when (tab) {
            TAB_MEMORY -> "等级由印证次数决定：1 假设 · 2 观察 · ≥3 已验证；分类会随案例自动生长，也可手动合并。"
            TAB_CASE -> "案例卡由任务结束后的模型总结生成；只有「已验证」的卡会参与任务召回。"
            TAB_SKILL -> "技能库只做匹配日志，不注入、不执行；同一件事成功 3 次才会固化。"
            else -> "过程记录是案例和技能学习的原料；保留期在「过程记录清理」里设置。"
        }
        binding.etSearch.hint = when (tab) {
            TAB_MEMORY -> "搜索记忆内容、应用名…"
            TAB_CASE -> "搜索案例目标、路径、坑…"
            TAB_SKILL -> "搜索技能名、关键词…"
            else -> "搜索任务目标…"
        }
    }

    private fun renderFilters() {
        binding.llCategories.removeAllViews()
        if (tab == TAB_MEMORY) {
            binding.hsCategories.visibility = View.VISIBLE
            addChip(binding.llCategories, "全部", filterCat == "all") {
                filterCat = "all"; shown = PAGE; renderFilters(); renderList()
            }
            for (c in categories) {
                val label = c.name + if (c.status == CategoryStore.STATUS_CANDIDATE) " ·候选" else ""
                addChip(binding.llCategories, label, filterCat == c.id) {
                    filterCat = c.id; shown = PAGE; renderFilters(); renderList()
                }
            }
        } else {
            binding.hsCategories.visibility = View.GONE
        }

        binding.llLevels.removeAllViews()
        binding.tvAppFilter.visibility = if (tab == TAB_MEMORY) View.VISIBLE else View.GONE
        binding.tvAppFilter.text = "应用：" + appFilterLabel()
        when (tab) {
            TAB_MEMORY -> {
                binding.hsLevels.visibility = View.VISIBLE
                addChip(binding.llLevels, "全部", filterLevel == "all") { filterLevel = "all"; shown = PAGE; renderFilters(); renderList() }
                addChip(binding.llLevels, "已验证", filterLevel == "verified") { filterLevel = "verified"; shown = PAGE; renderFilters(); renderList() }
                addChip(binding.llLevels, "观察", filterLevel == "observed") { filterLevel = "observed"; shown = PAGE; renderFilters(); renderList() }
                addChip(binding.llLevels, "假设", filterLevel == "assumed") { filterLevel = "assumed"; shown = PAGE; renderFilters(); renderList() }
            }
            TAB_CASE -> {
                binding.hsLevels.visibility = View.VISIBLE
                addChip(binding.llLevels, "全部", filterLevel == "all") { filterLevel = "all"; shown = PAGE; renderFilters(); renderList() }
                addChip(binding.llLevels, "已验证", filterLevel == "verified") { filterLevel = "verified"; shown = PAGE; renderFilters(); renderList() }
                addChip(binding.llLevels, "草稿", filterLevel == "draft") { filterLevel = "draft"; shown = PAGE; renderFilters(); renderList() }
            }
            TAB_SKILL -> binding.hsLevels.visibility = View.GONE
            else -> {
                binding.hsLevels.visibility = View.VISIBLE
                val states = arrayOf("all" to "全部", "done" to "完成", "fail" to "失败", "stop" to "手动停止", "running" to "未结束")
                for (s in states) {
                    addChip(binding.llLevels, s.second, filterEp == s.first) {
                        filterEp = s.first
                        shown = PAGE
                        renderFilters()
                        renderList()
                    }
                }
            }
        }
    }

    private fun appFilterLabel(): String = when (filterApp) {
        "all" -> "全部"
        MemoryStore.SCOPE_GLOBAL -> "通用"
        else -> appLabel(filterApp)
    }

    private fun showAppFilterDialog() {
        val scopes = ArrayList<String>()
        scopes.add("all")
        scopes.add(MemoryStore.SCOPE_GLOBAL)
        for (e in memory) {
            if (e.scope.isNotBlank() && !scopes.contains(e.scope)) scopes.add(e.scope)
        }
        val labels = scopes.map { s ->
            when (s) {
                "all" -> "全部应用"
                MemoryStore.SCOPE_GLOBAL -> "通用（所有应用）"
                else -> appLabel(s) + "  ·  " + s
            }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("按应用筛选")
            .setItems(labels) { _, which ->
                filterApp = scopes[which]
                shown = PAGE
                renderFilters()
                renderList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 列表渲染 ----------------

    private fun clearListKeepingEmpty() {
        for (i in binding.llList.childCount - 1 downTo 0) {
            if (binding.llList.getChildAt(i) !== binding.tvEmpty) binding.llList.removeViewAt(i)
        }
        binding.tvEmpty.visibility = View.GONE
    }

    private fun renderList() {
        clearListKeepingEmpty()
        binding.btnLoadMore.visibility = View.GONE
        when (tab) {
            TAB_MEMORY -> renderMemoryList()
            TAB_CASE -> renderCaseList()
            TAB_SKILL -> renderSkillList()
            else -> renderEpisodeList()
        }
    }

    private fun renderMemoryList() {
        val list = filteredMemory()
        binding.tvListMeta.text = "共 " + memory.size + " 条 · 当前 " + list.size + " 条 · 分类 " +
            categories.size + " 个" + categoryHint()
        if (list.isEmpty()) {
            if (memory.isEmpty()) {
                showEmpty("还没有长期记忆", "跑一个任务让它自己攒，或者点右上角 ＋ 手动加一条")
            } else {
                showEmpty("没有符合筛选条件的记忆", "换个分类 / 等级 / 应用，或者换个关键词试试")
            }
            return
        }
        if (grouped && filterCat == "all") {
            val order = ArrayList<String>()
            for (c in categories) order.add(c.id)
            if (!order.contains(MemoryCategory.MISC)) order.add(MemoryCategory.MISC)
            var remaining = shown
            for (cid in order) {
                if (remaining <= 0) break
                val group = list.filter { knownCat(it.cat) == cid }
                if (group.isEmpty()) continue
                addCategoryHeader(cid, group.size)
                val takeN = minOf(group.size, remaining)
                for (e in group.subList(0, takeN)) addMemoryItem(e)
                remaining -= takeN
            }
        } else {
            for (e in list.take(shown)) addMemoryItem(e)
        }
        updateLoadMore(list.size)
    }

    private fun addCategoryHeader(catId: String, count: Int) {
        val cat = categories.firstOrNull { it.id == catId }
        val name = cat?.name ?: MemoryCategory.label(catId)
        val suffix = if (cat != null && cat.status == CategoryStore.STATUS_CANDIDATE) "（候选）" else ""
        val tv = TextView(this)
        tv.text = "● " + name + suffix + "  ·  " + count + " 条"
        tv.textSize = 12f
        tv.setTextColor(catColor(catId))
        tv.setTypeface(Typeface.DEFAULT_BOLD)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(10)
        lp.bottomMargin = dp(4)
        lp.leftMargin = dp(4)
        tv.layoutParams = lp
        tv.setOnClickListener {
            filterCat = catId
            shown = PAGE
            renderFilters()
            renderList()
        }
        binding.llList.addView(tv)
    }

    private fun filteredMemory(): List<MemoryStore.Entry> {
        val q = search.lowercase(Locale.getDefault())
        return memory.filter { e ->
            val c = knownCat(e.cat)
            val okCat = filterCat == "all" || c == filterCat
            val okLevel = when (filterLevel) {
                "verified" -> e.hits >= 3
                "observed" -> e.hits == 2
                "assumed" -> e.hits == 1
                else -> true
            }
            val okApp = when (filterApp) {
                "all" -> true
                MemoryStore.SCOPE_GLOBAL -> e.scope == MemoryStore.SCOPE_GLOBAL
                else -> e.scope == filterApp
            }
            val okSearch = q.isEmpty() || e.text.lowercase(Locale.getDefault()).contains(q) ||
                appLabel(e.scope).lowercase(Locale.getDefault()).contains(q) ||
                e.scope.lowercase(Locale.getDefault()).contains(q)
            okCat && okLevel && okApp && okSearch
        }.sortedWith(compareByDescending<MemoryStore.Entry> { it.hits }.thenByDescending { it.updatedAt })
    }

    private fun addMemoryItem(e: MemoryStore.Entry) {
        val item = ItemMemoryBinding.inflate(layoutInflater, binding.llList, false)
        val level = MemoryStore.levelOf(e.hits)
        item.tvLevel.text = "● " + levelName(level)
        item.tvLevel.setTextColor(levelColor(level))
        item.tvScope.text = appLabel(e.scope)
        item.tvCategory.text = catName(e.cat)
        item.tvCategory.setTextColor(catColor(e.cat))
        item.tvTime.text = relTime(e.updatedAt)
        item.tvText.text = e.text
        val source = if (e.ep.isNotBlank()) " · 来自任务" else ""
        item.tvMeta.text = "印证 " + e.hits + " 次" + source + " · " + relTime(e.updatedAt)
        item.root.setOnClickListener { v -> haptic(v); showMemorySheet(e) }
        binding.llList.addView(item.root)
    }

    private fun renderCaseList() {
        val list = filteredCases()
        val verified = cases.count { it.verified }
        binding.tvListMeta.text = "共 " + cases.size + " 张 · 已验证 " + verified + " · 草稿 " + (cases.size - verified)
        if (list.isEmpty()) {
            if (cases.isEmpty()) showEmpty("还没有案例卡", "任务结束后会由模型自动总结一张，不需要手动建")
            else showEmpty("没有符合筛选条件的案例", "换个筛选条件或关键词试试")
            return
        }
        for (c in list.take(shown)) addCaseItem(c)
        updateLoadMore(list.size)
    }

    private fun filteredCases(): List<ExperienceStore.CaseCard> {
        val q = search.lowercase(Locale.getDefault())
        return cases.filter { c ->
            val okLevel = when (filterLevel) {
                "verified" -> c.verified
                "draft" -> !c.verified
                else -> true
            }
            val okSearch = q.isEmpty() || c.goal.lowercase(Locale.getDefault()).contains(q) ||
                c.path.lowercase(Locale.getDefault()).contains(q) ||
                c.pitfall.lowercase(Locale.getDefault()).contains(q)
            okLevel && okSearch
        }.sortedWith(compareByDescending<ExperienceStore.CaseCard> { it.verified }.thenByDescending { it.updatedAt })
    }

    private fun addCaseItem(c: ExperienceStore.CaseCard) {
        val item = ItemCaseBinding.inflate(layoutInflater, binding.llList, false)
        item.tvBadge.text = if (c.verified) "● 已验证" else "○ 草稿"
        item.tvBadge.setTextColor(if (c.verified) color(R.color.success) else color(R.color.text_tertiary))
        val caseCat = if (c.cat.isBlank()) MemoryCategory.classify(c.goal + " " + c.path) else c.cat
        item.tvCategory.text = catName(caseCat)
        item.tvCategory.setTextColor(catColor(caseCat))
        item.tvTime.text = relTime(c.updatedAt)
        item.tvGoal.text = c.goal
        item.tvPath.text = "路径：" + c.path
        if (c.pitfall.isBlank()) {
            item.tvPitfall.visibility = View.GONE
        } else {
            item.tvPitfall.visibility = View.VISIBLE
            item.tvPitfall.text = "坑：" + c.pitfall
        }
        item.tvMeta.text = "成功 " + c.successCount + " 次" + if (c.humanBad) " · 用户标记不满意" else ""
        item.root.setOnClickListener { v -> haptic(v); showCaseSheet(c) }
        binding.llList.addView(item.root)
    }

    private fun renderSkillList() {
        val list = filteredSkills()
        binding.tvListMeta.text = "共 " + skills.size + " 条 · 当前 " + list.size + " 条 · 只做匹配日志"
        if (list.isEmpty()) {
            if (skills.isEmpty()) showEmpty("技能库还是空的", "同一件事成功完成 3 次，才会固化成一条技能")
            else showEmpty("没有符合筛选条件的技能", "换个关键词试试")
            return
        }
        for (s in list.take(shown)) addSkillItem(s)
        updateLoadMore(list.size)
    }

    private fun filteredSkills(): List<Skill> {
        val q = search.lowercase(Locale.getDefault())
        return skills.filter { s ->
            q.isEmpty() || s.name.lowercase(Locale.getDefault()).contains(q) ||
                s.keywords.any { k -> k.lowercase(Locale.getDefault()).contains(q) }
        }.sortedByDescending { it.successCount }
    }

    private fun addSkillItem(s: Skill) {
        val item = ItemSkillBinding.inflate(layoutInflater, binding.llList, false)
        item.tvName.text = s.name
        item.tvCount.text = "成功 " + s.successCount + " 次"
        item.tvCategory.text = catName(MemoryCategory.classify(s.name + " " + s.keywords.joinToString(" ")))
        item.tvCategory.setTextColor(catColor(MemoryCategory.classify(s.name + " " + s.keywords.joinToString(" "))))
        item.tvKeywords.text = if (s.keywords.isEmpty()) "关键词：（没有）" else "关键词：" + s.keywords.joinToString(" / ")
        item.tvSteps.text = s.steps.size.toString() + " 步 · 只用于匹配日志，不注入不执行"
        item.root.setOnClickListener { v -> haptic(v); showSkillSheet(s) }
        binding.llList.addView(item.root)
    }

    private fun renderEpisodeList() {
        val list = filteredEpisodes()
        binding.tvListMeta.text = "共 " + episodes.size + " 局 · 当前 " + list.size + " 局 · 按日期分组"
        if (list.isEmpty()) {
            if (episodes.isEmpty()) showEmpty("还没有过程记录", "设置 → 行为 里可以打开「记录 Episode」；跑一个任务就有了")
            else showEmpty("没有符合筛选条件的记录", "换个状态或关键词试试")
            return
        }
        var remaining = shown
        var lastDate = ""
        for (ep in list) {
            if (remaining <= 0) break
            val d = dateLabel(ep.startAt)
            if (d != lastDate) {
                val dayCount = list.count { dateLabel(it.startAt) == d }
                addSectionHeader(d + "  ·  " + dayCount + " 局", color(R.color.text_secondary))
                lastDate = d
            }
            addEpisodeItem(ep)
            remaining--
        }
        updateLoadMore(list.size)
    }

    private fun filteredEpisodes(): List<EpisodeRecorder.EpisodeSummary> {
        val q = search.lowercase(Locale.getDefault())
        return episodes.filter { ep ->
            val okState = when (filterEp) {
                "done" -> ep.ended && ep.success
                "fail" -> ep.ended && !ep.success && ep.exitReason != "manual_stop"
                "stop" -> ep.exitReason == "manual_stop"
                "running" -> !ep.ended
                else -> true
            }
            val okSearch = q.isEmpty() || ep.goal.lowercase(Locale.getDefault()).contains(q)
            okState && okSearch
        }
    }

    private fun addEpisodeItem(ep: EpisodeRecorder.EpisodeSummary) {
        val item = ItemEpisodeBinding.inflate(layoutInflater, binding.llList, false)
        val state = episodeState(ep)
        item.tvState.text = "● " + state
        item.tvState.setTextColor(episodeColor(ep))
        item.tvTime.text = clockTime(ep.startAt)
        item.tvGoal.text = ep.goal.ifBlank { "（没有目标）" }
        item.tvMeta.text = ep.steps.toString() + " 步 · " + exitReasonLabel(ep.exitReason) +
            if (ep.ended) "" else " · 未正常结束"
        item.root.setOnClickListener { v -> haptic(v); showEpisodeSheet(ep) }
        binding.llList.addView(item.root)
    }

    private fun addSectionHeader(text: String, colorInt: Int) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 11f
        tv.setTextColor(colorInt)
        tv.setTypeface(Typeface.DEFAULT_BOLD)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(8)
        lp.bottomMargin = dp(4)
        lp.leftMargin = dp(4)
        tv.layoutParams = lp
        binding.llList.addView(tv)
    }

    private fun updateLoadMore(total: Int) {
        if (shown < total) {
            binding.btnLoadMore.visibility = View.VISIBLE
            binding.btnLoadMore.text = "加载更多（还有 " + (total - shown) + " 条）"
        } else {
            binding.btnLoadMore.visibility = View.GONE
        }
    }

    private fun showEmpty(title: String, hint: String) {
        binding.llList.removeView(binding.tvEmpty)
        binding.llList.addView(binding.tvEmpty)
        binding.tvEmpty.text = title + "\n\n" + hint
        binding.tvEmpty.visibility = View.VISIBLE
    }

    // ---------------- 长期记忆详情 / 新建 ----------------

    private fun showMemorySheet(entry: MemoryStore.Entry?) {
        val sheet = SheetMemoryItemBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        val oldEntry = entry
        val isNew = oldEntry == null

        sheet.tvSheetTitle.text = if (isNew) "新建记忆" else "记忆详情"
        var scope = oldEntry?.scope ?: MemoryStore.SCOPE_GLOBAL
        var cat = if (isNew) "" else knownCat(oldEntry!!.cat)
        var pendingHits: Int? = null

        sheet.etText.setText(oldEntry?.text ?: "")
        sheet.etText.setSelection(sheet.etText.text?.length ?: 0)
        updateCharCount(sheet.tvCharCount, sheet.etText.text?.length ?: 0)
        sheet.etText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateCharCount(sheet.tvCharCount, s?.length ?: 0)
            }
        })

        fun refreshScope() {
            sheet.btnScope.text = if (scope == MemoryStore.SCOPE_GLOBAL) "通用（所有应用）" else appLabel(scope)
        }
        fun refreshCat() {
            if (cat.isBlank()) {
                sheet.btnCategory.text = "自动分类（按内容）"
                sheet.btnCategory.setTextColor(color(R.color.text_secondary))
            } else {
                sheet.btnCategory.text = catName(cat)
                sheet.btnCategory.setTextColor(catColor(cat))
            }
        }
        fun refreshLevel() {
            val hits = pendingHits ?: oldEntry?.hits ?: 1
            val level = MemoryStore.levelOf(hits)
            sheet.tvLevelLabel.text = "印证等级：" + levelName(level) + "（hits " + hits + "）"
            sheet.tvLevelLabel.setTextColor(levelColor(level))
        }
        refreshScope(); refreshCat(); refreshLevel()

        sheet.btnScope.setOnClickListener { v ->
            haptic(v)
            showScopeDialog(scope) { picked -> scope = picked; refreshScope() }
        }
        sheet.btnCategory.setOnClickListener { v ->
            haptic(v)
            showCategoryDialog(cat) { picked -> cat = picked; refreshCat() }
        }
        sheet.btnMarkVerified.setOnClickListener { v ->
            haptic(v); pendingHits = 3; refreshLevel()
        }
        sheet.btnMarkAssumed.setOnClickListener { v ->
            haptic(v); pendingHits = 1; refreshLevel()
        }

        if (oldEntry != null) {
            val epText = if (oldEntry.ep.isNotBlank()) " · 来源任务 " + oldEntry.ep else ""
            sheet.tvMeta.text = "印证 " + oldEntry.hits + " 次 · " + relTime(oldEntry.updatedAt) + epText
            sheet.btnDelete.visibility = View.VISIBLE
            sheet.btnDelete.setOnClickListener { v ->
                haptic(v)
                confirmDeleteMemory(oldEntry) { dialog.dismiss() }
            }
        } else {
            sheet.tvMeta.text = "手动添加的记忆会以「假设」开始；内容会自动清洗（≤80 字，含坐标/id 的会被丢弃）。"
            sheet.btnDelete.visibility = View.GONE
        }

        sheet.btnSave.setOnClickListener {
            val raw = sheet.etText.text?.toString()?.trim().orEmpty()
            if (raw.length < 3) {
                toast("内容太短（至少 3 个字）")
                return@setOnClickListener
            }
            val clean = MemoryStore.sanitize(raw)
            if (clean.isBlank()) {
                toast("内容含坐标 / id / #编号，或者太短，已拒绝")
                return@setOnClickListener
            }
            val app = applicationContext
            thread(name = "whale-memory-save") {
                var ok: Boolean
                var msg: String
                if (oldEntry == null) {
                    ok = MemoryStore.add(app, scope, clean, cat)
                    msg = if (ok) "已添加" else "添加失败"
                } else {
                    val r = MemoryStore.update(app, oldEntry.scope, oldEntry.text, scope, clean, cat)
                    ok = r.ok
                    msg = r.message
                }
                val hits = pendingHits
                if (ok && hits != null) MemoryStore.setHits(app, scope, clean, hits)
                runOnUiThread {
                    toast(msg)
                    if (ok) {
                        dialog.dismiss()
                        reloadAll()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun updateCharCount(tv: TextView, n: Int) {
        tv.text = n.toString() + " / 80"
        tv.setTextColor(color(if (n > 80) R.color.danger else R.color.text_secondary))
    }

    private fun confirmDeleteMemory(entry: MemoryStore.Entry, onDone: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除这条记忆？")
            .setMessage("会先在备份里留一份，可在「备份与恢复」里找回。")
            .setPositiveButton("删除") { _, _ ->
                thread(name = "whale-memory-del") {
                    val ok = MemoryStore.delete(applicationContext, entry.scope, entry.text)
                    runOnUiThread {
                        toast(if (ok) "已删除" else "删除失败")
                        if (ok) {
                            onDone()
                            reloadAll()
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showScopeDialog(current: String, onPick: (String) -> Unit) {
        val scopes = ArrayList<String>()
        scopes.add(MemoryStore.SCOPE_GLOBAL)
        for (e in memory) {
            if (e.scope.isNotBlank() && !scopes.contains(e.scope)) scopes.add(e.scope)
        }
        if (!scopes.contains(current)) scopes.add(current)
        val labels = ArrayList<String>()
        for (s in scopes) {
            labels.add(if (s == MemoryStore.SCOPE_GLOBAL) "通用（所有应用）" else appLabel(s) + "  ·  " + s)
        }
        labels.add("手动输入包名…")
        MaterialAlertDialogBuilder(this)
            .setTitle("作用范围")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < scopes.size) onPick(scopes[which])
                else showInputDialog("输入应用包名", "") { pkg ->
                    if (pkg.isNotBlank()) onPick(pkg.trim())
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showCategoryDialog(current: String, onPick: (String) -> Unit) {
        val items = ArrayList<Pair<String, String>>()
        for (c in categories) {
            val suffix = if (c.status == CategoryStore.STATUS_CANDIDATE) "（候选）" else ""
            items.add(c.id to c.name + suffix)
        }
        val labels = ArrayList<String>()
        for (it in items) labels.add(it.second)
        labels.add("新建分类…")
        MaterialAlertDialogBuilder(this)
            .setTitle("分类")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < items.size) {
                    onPick(items[which].first)
                } else {
                    showInputDialog("新分类名（≤6 字）", "") { name ->
                        if (name.isBlank()) return@showInputDialog
                        thread(name = "whale-cat-new") {
                            val created = CategoryStore.add(applicationContext, name.trim(), "", true)
                            runOnUiThread {
                                if (created == null) {
                                    toast("创建失败（重名 / 已满 20 个 / 名字不合法）")
                                } else {
                                    onPick(created.id)
                                    reloadAll()
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showInputDialog(title: String, initial: String, onOk: (String) -> Unit) {
        val edit = EditText(this)
        edit.setText(initial)
        edit.setSingleLine(true)
        edit.setPadding(dp(20), dp(8), dp(20), 0)
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(edit)
            .setPositiveButton("确定") { _, _ -> onOk(edit.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 案例卡 ----------------

    private fun showCaseSheet(card: ExperienceStore.CaseCard) {
        val sheet = SheetCaseItemBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "案例卡"
        sheet.etGoal.setText(card.goal)
        sheet.etDoneWhen.setText(card.doneWhen)
        sheet.etPath.setText(card.path)
        sheet.etPitfall.setText(card.pitfall)
        sheet.swVerified.isChecked = card.verified
        val epText = if (card.ep.isNotBlank()) " · 来源 " + card.ep else ""
        val badText = if (card.humanBad) " · 用户标记不满意" else ""
        sheet.tvMeta.text = "成功 " + card.successCount + " 次 · " + relTime(card.updatedAt) + epText + badText
        sheet.btnCopy.setOnClickListener { v ->
            haptic(v)
            copyText("目标：" + card.goal + "\n路径：" + card.path + "\n坑：" + card.pitfall)
        }
        sheet.btnDelete.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("删除这张案例卡？")
                .setMessage("会先自动备份 cases.json。")
                .setPositiveButton("删除") { _, _ ->
                    thread(name = "whale-case-del") {
                        val ok = ExperienceStore.delete(applicationContext, card.goal)
                        runOnUiThread {
                            toast(if (ok) "已删除" else "删除失败")
                            if (ok) {
                                dialog.dismiss()
                                reloadAll()
                            }
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        sheet.btnSave.setOnClickListener {
            val goal = sheet.etGoal.text?.toString()?.trim().orEmpty()
            if (goal.length < 2) {
                toast("目标太短（至少 2 个字）")
                return@setOnClickListener
            }
            val doneWhen = sheet.etDoneWhen.text?.toString()?.trim().orEmpty()
            val path = sheet.etPath.text?.toString()?.trim().orEmpty()
            val pitfall = sheet.etPitfall.text?.toString()?.trim().orEmpty()
            val verified = sheet.swVerified.isChecked
            thread(name = "whale-case-save") {
                val ok = ExperienceStore.update(
                    applicationContext, card.goal, goal.take(40), doneWhen.take(60),
                    path.take(120), pitfall.take(160), verified, card.cat
                )
                runOnUiThread {
                    toast(if (ok) "已保存" else "保存失败（可能和已有案例冲突）")
                    if (ok) {
                        dialog.dismiss()
                        reloadAll()
                    }
                }
            }
        }
        dialog.show()
    }

    // ---------------- 技能库 ----------------

    private fun showSkillSheet(skill: Skill) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(6), dp(20), 0)

        val nameTv = TextView(this)
        nameTv.text = skill.name
        nameTv.textSize = 16f
        nameTv.setTextColor(color(R.color.text_primary))
        nameTv.setTypeface(Typeface.DEFAULT_BOLD)
        box.addView(nameTv)

        val cat = MemoryCategory.classify(skill.name + " " + skill.keywords.joinToString(" "))
        val catTv = TextView(this)
        catTv.text = "分类：" + catName(cat) + " · 成功 " + skill.successCount + " 次 · " + skill.steps.size + " 步"
        catTv.textSize = 12f
        catTv.setTextColor(color(R.color.text_secondary))
        catTv.setPadding(0, dp(4), 0, dp(10))
        box.addView(catTv)

        val til = TextInputLayout(this)
        til.hint = "关键词（逗号分隔，用于匹配）"
        val et = TextInputEditText(this)
        et.setText(skill.keywords.joinToString("，"))
        et.textSize = 14f
        til.addView(et)
        box.addView(til)

        val stepsTv = TextView(this)
        val sb = StringBuilder()
        for (i in skill.steps.indices) {
            sb.append(i + 1).append(". ").append(skill.steps[i]).append('\n')
        }
        stepsTv.text = if (skill.steps.isEmpty()) "（没有步骤记录）" else sb.toString().trim()
        stepsTv.textSize = 12f
        stepsTv.setTextColor(color(R.color.text_secondary))
        stepsTv.setTextIsSelectable(true)
        stepsTv.setPadding(0, dp(8), 0, dp(8))
        val stepsScroll = ScrollView(this)
        stepsScroll.addView(stepsTv)
        box.addView(stepsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, dp(8), 0, dp(4))
        val copyBtn = Button(this)
        copyBtn.text = "复制步骤"
        copyBtn.setBackgroundResource(R.drawable.btn_ghost)
        copyBtn.setTextColor(color(R.color.accent))
        copyBtn.textSize = 13f
        copyBtn.setOnClickListener { v ->
            haptic(v)
            copyText(skill.steps.joinToString("\n"))
        }
        btnRow.addView(copyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(btnRow)

        val scroll = ScrollView(this)
        scroll.addView(box)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("技能详情")
            .setView(scroll)
            .setPositiveButton("保存关键词") { _, _ ->
                val raw = et.text?.toString().orEmpty()
                val kws = raw.split("，", ",", "、", " ", "\n")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(8)
                thread(name = "whale-skill-save") {
                    val ok = SkillStore.updateKeywords(applicationContext, skill.id, kws)
                    runOnUiThread {
                        toast(if (ok) "已保存 " + kws.size + " 个关键词" else "保存失败")
                        if (ok) reloadAll()
                    }
                }
            }
            .setNeutralButton("删除") { _, _ ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("删除这条技能？")
                    .setMessage("会先自动备份 skills.json。")
                    .setPositiveButton("删除") { _, _ ->
                        thread(name = "whale-skill-del") {
                            val ok = SkillStore.delete(applicationContext, skill.id)
                            runOnUiThread {
                                toast(if (ok) "已删除" else "删除失败")
                                if (ok) reloadAll()
                            }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("关闭", null)
            .create()
        dialog.show()
    }

    // ---------------- 过程记录 ----------------

    private fun showEpisodeSheet(ep: EpisodeRecorder.EpisodeSummary) {
        val sheet = SheetEpisodeDetailBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = ep.goal.ifBlank { "过程记录" }
        sheet.tvMeta.text = fullTime(ep.startAt) + " · " + ep.steps + " 步 · " + exitReasonLabel(ep.exitReason) +
            if (ep.ended) "" else " · 未正常结束"
        sheet.scrollSteps.layoutParams = sheet.scrollSteps.layoutParams.apply { height = dp(360) }
        sheet.btnCopy.isEnabled = false
        val app = applicationContext
        thread(name = "whale-ep-load") {
            val events = runCatching { EpisodeRecorder.loadEpisode(app, ep.ep) }.getOrDefault(emptyList())
            val raw = runCatching { EpisodeRecorder.rawEpisodeText(app, ep.ep) }.getOrDefault("")
            runOnUiThread {
                fillEpisodeSteps(sheet.llSteps, events)
                sheet.btnCopy.isEnabled = true
                sheet.btnCopy.setOnClickListener { v ->
                    haptic(v)
                    copyText(raw)
                }
            }
        }
        sheet.btnDelete.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("删除这一局的记录？")
                .setMessage("会先备份当天的过程记录文件，可从备份恢复。")
                .setPositiveButton("删除") { _, _ ->
                    thread(name = "whale-ep-del") {
                        val ok = EpisodeRecorder.delete(app, ep.ep)
                        runOnUiThread {
                            toast(if (ok) "已删除" else "删除失败")
                            if (ok) {
                                dialog.dismiss()
                                reloadAll()
                            }
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        dialog.show()
    }

    private fun fillEpisodeSteps(parent: LinearLayout, events: List<JSONObject>) {
        parent.removeAllViews()
        if (events.isEmpty()) {
            val tv = TextView(this)
            tv.text = "（这局的记录读不到，可能文件已被清理）"
            tv.textSize = 12f
            tv.setTextColor(color(R.color.text_secondary))
            parent.addView(tv)
            return
        }
        for (o in events) {
            val type = o.optString("type")
            val text: String
            if (type == "start") {
                text = "开始 · " + o.optString("goal") + "\n完成判定：" + o.optString("doneWhen")
            } else if (type == "end") {
                text = "结束 · " + exitReasonLabel(o.optString("exitReason")) + "\n" + o.optString("reason")
            } else {
                val pkg = o.optString("pkg")
                text = "第" + o.optInt("step") + "步 · " + o.optString("action") + "\n→ " +
                    o.optString("result") + " · " + o.optLong("ms") + "ms" +
                    if (pkg.isNotBlank()) "\n" + pkg else ""
            }
            val tv = TextView(this)
            tv.text = text
            tv.textSize = 12f
            tv.setTextColor(color(if (type == "end") R.color.text_primary else R.color.text_secondary))
            tv.setTextIsSelectable(true)
            tv.setPadding(dp(2), dp(4), dp(2), dp(10))
            parent.addView(tv)
        }
    }

    // ---------------- 更多菜单 ----------------

    private fun showMoreSheet() {
        val sheet = SheetMoreBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "更多"
        sheet.tvMoreHint.text = "记忆中心 · 导出 / 导入 / 注入 / 清理 / 备份 / 分类"
        sheet.llMoreRows.removeAllViews()

        addMoreRow(sheet.llMoreRows, R.drawable.ic_copy, "导出长期记忆 JSON", null) {
            dialog.dismiss()
            exportJsonLauncher.launch("whale-memory.json")
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_copy, "导出长期记忆 Markdown", null) {
            dialog.dismiss()
            exportMdLauncher.launch("whale-memory.md")
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_folder, "导出全部过程记录", null) {
            dialog.dismiss()
            exportEpisodeLauncher.launch("whale-episodes-" + stamp() + ".txt")
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_folder, "导入长期记忆", null) {
            dialog.dismiss()
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_settings, "记忆注入设置", null) {
            dialog.dismiss()
            showInjectSheet()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_delete, "过程记录清理", null) {
            dialog.dismiss()
            showCleanupSheet()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_history, "备份与恢复", null) {
            dialog.dismiss()
            showBackupSheet()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_model, "分类管理", categoryHint()) {
            dialog.dismiss()
            showCategoriesSheet()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_settings, "黑名单管理", null) {
            dialog.dismiss()
            showRulesDialog()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_swap, if (grouped) "切换为平铺视图" else "切换为分组视图", null) {
            grouped = !grouped
            renderList()
            dialog.dismiss()
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_delete, "清空长期记忆", null, true) {
            dialog.dismiss()
            confirmClear("清空长期记忆？", "共 " + memory.size + " 条，会先自动备份。") {
                thread(name = "whale-clear") {
                    MemoryStore.clear(applicationContext)
                    runOnUiThread { toast("已清空"); reloadAll() }
                }
            }
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_delete, "清空案例卡", null, true) {
            dialog.dismiss()
            confirmClear("清空案例卡？", "共 " + cases.size + " 张，会先自动备份。") {
                thread(name = "whale-clear") {
                    ExperienceStore.clear(applicationContext)
                    runOnUiThread { toast("已清空"); reloadAll() }
                }
            }
        }
        addMoreRow(sheet.llMoreRows, R.drawable.ic_delete, "清空技能库", null, true) {
            dialog.dismiss()
            confirmClear("清空技能库？", "共 " + skills.size + " 条，会先自动备份。") {
                thread(name = "whale-clear") {
                    SkillStore.clear(applicationContext)
                    runOnUiThread { toast("已清空"); reloadAll() }
                }
            }
        }
        dialog.show()
    }

    private fun addMoreRow(
        parent: LinearLayout,
        iconRes: Int,
        title: String,
        value: String?,
        danger: Boolean = false,
        onClick: () -> Unit
    ) {
        val row = ItemSheetRowBinding.inflate(layoutInflater, parent, false)
        row.ivIcon.setImageResource(iconRes)
        row.ivIcon.setColorFilter(color(if (danger) R.color.danger else R.color.text_secondary))
        row.tvTitle.text = title
        row.tvTitle.setTextColor(color(if (danger) R.color.danger else R.color.text_primary))
        if (value.isNullOrBlank()) {
            row.tvValue.visibility = View.GONE
        } else {
            row.tvValue.visibility = View.VISIBLE
            row.tvValue.text = value
        }
        row.root.setOnClickListener {
            haptic(it)
            onClick()
        }
        parent.addView(row.root)
    }

    private fun showRulesDialog() {
        val edit = EditText(this)
        edit.setText(AppRules.blocked.joinToString("\n"))
        edit.hint = "一行一个包名"
        edit.gravity = Gravity.TOP
        edit.minLines = 6
        val scroll = ScrollView(this)
        scroll.setPadding(dp(16), dp(16), dp(16), 0)
        scroll.addView(edit)
        MaterialAlertDialogBuilder(this)
            .setTitle("黑名单（这些应用里不执行操作）")
            .setView(scroll)
            .setPositiveButton("保存") { _, _ ->
                val pkgs = edit.text.toString().lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toSet()
                AppRules.blocked = pkgs
                toast("已保存 " + pkgs.size + " 个包名")
            }
            .setNeutralButton("恢复默认") { _, _ ->
                AppRules.reset()
                toast("已恢复默认")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClear(title: String, message: String, onOk: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("确认清空") { _, _ -> onOk() }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 注入设置 ----------------

    private fun showInjectSheet() {
        val sheet = SheetInjectBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "记忆注入设置"
        sheet.tvInjectHint.text = "任务注入 = 通用 + 当前应用；聊天注入 = 通用 + 已验证的应用经验。两者都按印证次数排序。"
        var taskLimit = AgentConfig.memoryTaskLimit
        var chatLimit = AgentConfig.memoryChatLimit

        fun buildTaskChips() {
            sheet.llTaskChips.removeAllViews()
            for (n in intArrayOf(12, 24, 32, 40)) {
                addChip(sheet.llTaskChips, n.toString() + " 条", taskLimit == n) {
                    taskLimit = n
                    buildTaskChips()
                }
            }
        }
        fun buildChatChips() {
            sheet.llChatChips.removeAllViews()
            for (n in intArrayOf(8, 16, 24, 32)) {
                addChip(sheet.llChatChips, n.toString() + " 条", chatLimit == n) {
                    chatLimit = n
                    buildChatChips()
                }
            }
        }
        buildTaskChips()
        buildChatChips()
        sheet.swShowTags.isChecked = AgentConfig.memoryShowLevel
        sheet.btnPreview.setOnClickListener { v ->
            haptic(v)
            val block = MemoryStore.chatPromptBlock(this, chatLimit, sheet.swShowTags.isChecked)
            val tv = TextView(this)
            tv.text = if (block.isBlank()) "（现在还没有记忆，聊天注入是空的）" else block
            tv.textSize = 12f
            tv.setTextColor(color(R.color.text_secondary))
            tv.setTypeface(Typeface.MONOSPACE)
            tv.setTextIsSelectable(true)
            tv.setPadding(dp(20), dp(8), dp(20), dp(8))
            val scroll = ScrollView(this)
            scroll.addView(tv)
            MaterialAlertDialogBuilder(this)
                .setTitle("聊天注入预览（" + chatLimit + " 条上限）")
                .setView(scroll)
                .setPositiveButton("知道了", null)
                .show()
        }
        sheet.btnSave.setOnClickListener { v ->
            haptic(v)
            AgentConfig.memoryTaskLimit = taskLimit
            AgentConfig.memoryChatLimit = chatLimit
            AgentConfig.memoryShowLevel = sheet.swShowTags.isChecked
            toast("已保存，下一条任务 / 聊天生效")
            dialog.dismiss()
        }
        dialog.show()
    }

    // ---------------- 过程记录清理 ----------------

    private fun showCleanupSheet() {
        val sheet = SheetCleanupBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "过程记录清理"
        sheet.tvKeepLabel.text = "保留最近"
        sheet.tvExplain.text = "每次任务结束后自动清理；删除的记录先进回收站，回收站里的文件 7 天后彻底删除。"
        var keepDays = AgentConfig.episodeKeepDays
        val options = arrayOf(7 to "7 天", 14 to "14 天", 30 to "30 天", 90 to "90 天", 0 to "永久")
        fun buildKeepChips() {
            sheet.llKeepChips.removeAllViews()
            for (o in options) {
                addChip(sheet.llKeepChips, o.second, keepDays == o.first) {
                    keepDays = o.first
                    AgentConfig.episodeKeepDays = keepDays
                    buildKeepChips()
                }
            }
        }
        buildKeepChips()
        fun refreshStats() {
            thread(name = "whale-ep-stats") {
                val stats = EpisodeRecorder.stats(applicationContext)
                val trash = EpisodeRecorder.trashStats(applicationContext)
                runOnUiThread {
                    sheet.tvStats.text = "当前 " + stats.days + " 天 · " + stats.episodes + " 局 · " + sizeText(stats.bytes)
                    sheet.tvTrash.text = "回收站 " + trash.first + " 个文件 · " + sizeText(trash.second)
                }
            }
        }
        refreshStats()
        sheet.btnCleanNow.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("按保留期清理？")
                .setMessage(if (keepDays == 0) "现在是「永久保留」，不会删任何东西。" else "超过 " + keepDays + " 天的记录会移到回收站（可找回）。同时会保存这个保留期设置。")
                .setPositiveButton("清理") { _, _ ->
                    AgentConfig.episodeKeepDays = keepDays
                    thread(name = "whale-clean-now") {
                        val moved = EpisodeRecorder.prune(applicationContext, keepDays)
                        runOnUiThread {
                            toast("已清理 " + moved + " 个日期文件")
                            refreshStats()
                            reloadAll()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        sheet.btnClearTrash.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("清空回收站？")
                .setMessage("回收站里的过程记录会彻底删除，找不回来。")
                .setPositiveButton("彻底删除") { _, _ ->
                    thread(name = "whale-trash") {
                        EpisodeRecorder.clearTrash(applicationContext)
                        runOnUiThread {
                            toast("回收站已清空")
                            refreshStats()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        dialog.show()
    }

    // ---------------- 备份与恢复 ----------------

    private fun showBackupSheet() {
        val sheet = SheetBackupBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "备份与恢复"
        sheet.tvBackupHint.text = "每类文件保留最近 5 份备份；恢复前会先把当前版本再备份一次。"
        val app = applicationContext

        fun refresh() {
            thread(name = "whale-bak-list") {
                val list = runCatching { MemoryBackup.list(app) }.getOrDefault(emptyList())
                runOnUiThread {
                    sheet.llBackups.removeAllViews()
                    sheet.tvEmptyBackups.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    for (item in list) {
                        val row = ItemSheetRowBinding.inflate(layoutInflater, sheet.llBackups, false)
                        row.ivIcon.setImageResource(R.drawable.ic_history)
                        row.ivIcon.setColorFilter(color(R.color.text_secondary))
                        row.tvTitle.text = kindLabel(item.kind) + " · " + fullTime(item.time)
                        row.tvValue.visibility = View.VISIBLE
                        row.tvValue.text = sizeText(item.size)
                        row.root.setOnClickListener { v ->
                            haptic(v)
                            MaterialAlertDialogBuilder(this)
                                .setTitle("恢复这份备份？")
                                .setMessage("会用 " + kindLabel(item.kind) + " 的 " + fullTime(item.time) + " 版本覆盖当前文件（当前版本会先自动备份）。")
                                .setPositiveButton("恢复") { _, _ ->
                                    thread(name = "whale-restore") {
                                        val ok = MemoryBackup.restore(app, item)
                                        runOnUiThread {
                                            toast(if (ok) "已恢复" else "恢复失败")
                                            if (ok) {
                                                dialog.dismiss()
                                                reloadAll()
                                            }
                                        }
                                    }
                                }
                                .setNegativeButton("取消", null)
                                .show()
                        }
                        sheet.llBackups.addView(row.root)
                    }
                }
            }
        }
        refresh()
        sheet.btnBackupNow.setOnClickListener { v ->
            haptic(v)
            thread(name = "whale-backup") {
                val kinds = listOf("memory", "cases", "skills", "categories")
                val okCount = kinds.count { MemoryBackup.snapshot(app, it) }
                runOnUiThread {
                    toast(if (okCount == kinds.size) "已备份 4 份文件" else "部分备份失败（" + okCount + "/" + kinds.size + "）")
                    refresh()
                }
            }
        }
        sheet.btnClearBackups.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("清空备份？")
                .setMessage("所有历史备份会删除，不可恢复。")
                .setPositiveButton("清空") { _, _ ->
                    thread(name = "whale-bak-clear") {
                        MemoryBackup.clear(app)
                        runOnUiThread {
                            toast("备份已清空")
                            refresh()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        dialog.show()
    }

    // ==== PART3 ====
    // ---------------- 分类管理 ----------------

    private fun showCategoriesSheet() {
        val sheet = SheetCategoriesBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheet.root)
        sheet.tvSheetTitle.text = "分类管理"
        sheet.tvCategoryHint.text = "内置 5 类只是种子；分类会随案例由 AI 自动生长（候选 → 满 2 张案例转正），也可以人工合并。"
        sheet.tvAiHint.text = "「整理」会调用一次模型（消耗 token），先列出改动，确认后才落盘。"
        val app = applicationContext

        fun refresh() {
            thread(name = "whale-cat-list") {
                val list = runCatching { CategoryStore.list(app) }.getOrDefault(emptyList())
                val usage = HashMap<String, Int>()
                for (c in list) usage[c.id] = runCatching { CategoryStore.usageCount(app, c.id) }.getOrDefault(0)
                runOnUiThread {
                    sheet.llCategories.removeAllViews()
                    for (c in list) {
                        val n = usage[c.id] ?: 0
                        val row = ItemSheetRowBinding.inflate(layoutInflater, sheet.llCategories, false)
                        row.ivIcon.setImageResource(R.drawable.ic_folder)
                        row.ivIcon.setColorFilter(catColor(c.id))
                        var title = c.name
                        if (c.status == CategoryStore.STATUS_CANDIDATE) title += "（候选）"
                        if (c.builtin) title += " · 内置"
                        row.tvTitle.text = title
                        row.tvValue.visibility = View.VISIBLE
                        row.tvValue.text = n.toString() + " 条"
                        row.root.setOnClickListener { v ->
                            haptic(v)
                            showCategoryActions(c, { refresh() }, dialog)
                        }
                        sheet.llCategories.addView(row.root)
                    }
                }
            }
        }
        refresh()

        sheet.btnAiOrganize.setOnClickListener { v ->
            haptic(v)
            MaterialAlertDialogBuilder(this)
                .setTitle("让 AI 整理分类？")
                .setMessage("会调用一次模型（消耗 token），只给合并 / 改名 / 新增 / 删除建议，确认后才写入。")
                .setPositiveButton("开始整理") { _, _ -> runAiOrganize { refresh() } }
                .setNegativeButton("取消", null)
                .show()
        }
        sheet.btnNewCategory.setOnClickListener { v ->
            haptic(v)
            showInputDialog("新分类名（≤6 字）", "") { name ->
                if (name.isBlank()) return@showInputDialog
                thread(name = "whale-cat-add") {
                    val c = runCatching { CategoryStore.add(app, name.trim(), "", true) }.getOrNull()
                    runOnUiThread {
                        if (c == null) toast("创建失败（重名 / 已满 20 个 / 名字不合法）")
                        else {
                            toast("已创建：" + c.name)
                            refresh()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCategoryActions(cat: MemoryCategoryItem, refresh: () -> Unit, parentDialog: BottomSheetDialog) {
        val actions = ArrayList<String>()
        actions.add("重命名")
        actions.add("合并到其他分类…")
        if (!cat.builtin) actions.add("删除分类")
        MaterialAlertDialogBuilder(this)
            .setTitle(cat.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showInputDialog("新名字（≤6 字）", cat.name) { name ->
                        if (name.isBlank()) return@showInputDialog
                        thread(name = "whale-cat-rename") {
                            val ok = runCatching { CategoryStore.rename(applicationContext, cat.id, name.trim()) }.getOrDefault(false)
                            runOnUiThread {
                                toast(if (ok) "已重命名" else "重命名失败")
                                if (ok) {
                                    refresh()
                                    reloadAll()
                                }
                            }
                        }
                    }
                    1 -> {
                        val others = categories.filter { it.id != cat.id }
                        if (others.isEmpty()) {
                            toast("没有别的分类可以合并")
                        } else {
                            val labels = others.map { it.name }.toTypedArray()
                            MaterialAlertDialogBuilder(this)
                                .setTitle("合并到")
                                .setItems(labels) { _, i ->
                                    val to = others[i]
                                    thread(name = "whale-cat-merge") {
                                        val ok = runCatching { CategoryStore.merge(applicationContext, cat.id, to.id) }.getOrDefault(false)
                                        runOnUiThread {
                                            toast(if (ok) "已合并到 " + to.name else "合并失败")
                                            if (ok) {
                                                refresh()
                                                reloadAll()
                                            }
                                        }
                                    }
                                }
                                .setNegativeButton("取消", null)
                                .show()
                        }
                    }
                    else -> MaterialAlertDialogBuilder(this)
                        .setTitle("删除分类？")
                        .setMessage("「" + cat.name + "」下的条目会回到「其他」，不会丢。")
                        .setPositiveButton("删除") { _, _ ->
                            thread(name = "whale-cat-del") {
                                val ok = runCatching { CategoryStore.delete(applicationContext, cat.id) }.getOrDefault(false)
                                runOnUiThread {
                                    toast(if (ok) "已删除" else "删除失败")
                                    if (ok) {
                                        refresh()
                                        reloadAll()
                                    }
                                }
                            }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun runAiOrganize(onDone: () -> Unit) {
        val app = applicationContext
        if (AgentConfig.apiKey.isBlank()) {
            toast("先在设置里填 API Key")
            return
        }
        toast("整理中…（会调用一次模型）")
        thread(name = "whale-organize") {
            val cats = runCatching { CategoryStore.list(app) }.getOrDefault(emptyList())
            val cards = runCatching { ExperienceStore.list(app) }.getOrDefault(emptyList()).take(30)
            val sb = StringBuilder()
            sb.append("你在整理一个安卓 AI 的记忆分类表。现有分类（名字｜说明｜状态）：\n")
            for (c in cats) {
                sb.append("- ").append(c.name).append("｜").append(c.desc).append("｜")
                    .append(if (c.builtin) "内置" else c.status).append('\n')
            }
            sb.append("\n最近案例（目标｜路径｜坑）：\n")
            for (c in cards) {
                sb.append("- ").append(c.goal).append("｜").append(c.path).append("｜").append(c.pitfall).append('\n')
            }
            sb.append("\n请输出 JSON（不要 markdown）：{")
            sb.append("\"merges\":[{\"from\":\"\",\"to\":\"\"}],")
            sb.append("\"renames\":[{\"from\":\"\",\"to\":\"\"}],")
            sb.append("\"deletes\":[\"\"],")
            sb.append("\"adds\":[{\"name\":\"\",\"desc\":\"\"}]}")
            sb.append("。规则：合并同类；重命名；空的非内置分类可删；确实缺类别才加（名字≤6字）；没有改动就输出空数组。")
            val body = JSONObject()
            body.put("model", AgentConfig.model)
            body.put("temperature", 0.2)
            val messages = JSONArray()
            messages.put(JSONObject().put("role", "user").put("content", sb.toString()))
            body.put("messages", messages)
            val raw = runCatching { LlmClient.postJson(AgentConfig.apiUrl, AgentConfig.apiKey, body.toString()) }.getOrNull()
            val json = parseChoiceContent(raw)
            if (json == null) {
                runOnUiThread { toast("整理失败：模型返回无法解析") }
                return@thread
            }
            val preview = ArrayList<String>()
            val actions = ArrayList<() -> String>()
            runCatching {
                json.optJSONArray("renames")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val fromName = o.optString("from").trim()
                        val toName = o.optString("to").trim()
                        if (fromName.isBlank() || toName.isBlank()) continue
                        val from = CategoryStore.findByName(app, fromName) ?: continue
                        preview.add("改名：" + from.name + " → " + toName)
                        actions.add {
                            if (CategoryStore.rename(app, from.id, toName)) "改名：" + from.name + " → " + toName else ""
                        }
                    }
                }
                json.optJSONArray("merges")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val fromName = o.optString("from").trim()
                        val toName = o.optString("to").trim()
                        val from = CategoryStore.findByName(app, fromName) ?: continue
                        val to = CategoryStore.findByName(app, toName) ?: continue
                        if (from.id == to.id) continue
                        preview.add("合并：" + from.name + " → " + to.name)
                        actions.add {
                            if (CategoryStore.merge(app, from.id, to.id)) "合并：" + from.name + " → " + to.name else ""
                        }
                    }
                }
                json.optJSONArray("deletes")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i).trim()
                        val c = CategoryStore.findByName(app, name) ?: continue
                        if (c.builtin) continue
                        preview.add("删除分类：" + c.name)
                        actions.add {
                            if (CategoryStore.delete(app, c.id)) "删除分类：" + c.name else ""
                        }
                    }
                }
                json.optJSONArray("adds")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val name = o.optString("name").trim()
                        val desc = o.optString("desc").trim()
                        if (name.isBlank()) continue
                        preview.add("新增分类：" + name)
                        actions.add {
                            val c = CategoryStore.add(app, name, desc, false)
                            if (c == null) "" else "新增分类：" + c.name
                        }
                    }
                }
            }
            runOnUiThread {
                if (preview.isEmpty()) {
                    toast("这次没有可整理的改动")
                    return@runOnUiThread
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle("AI 分类整理建议（" + preview.size + " 项）")
                    .setMessage(preview.joinToString("\n") + "\n\n确认后才会写入分类表，写入前会自动备份。")
                    .setPositiveButton("确认应用") { _, _ ->
                        thread(name = "whale-organize-apply") {
                            val done = ArrayList<String>()
                            for (action in actions) {
                                val line = runCatching { action() }.getOrDefault("")
                                if (line.isNotBlank()) done.add(line)
                            }
                            CategoryStore.clearOrganizeHint(app)
                            runOnUiThread {
                                MaterialAlertDialogBuilder(this)
                                    .setTitle("已应用 " + done.size + " 项")
                                    .setMessage(if (done.isEmpty()) "没有实际改动" else done.joinToString("\n"))
                                    .setPositiveButton("知道了", null)
                                    .show()
                                onDone()
                                reloadAll()
                            }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private fun parseChoiceContent(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val content = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            val start = content.indexOf('{')
            if (start < 0) return null
            var depth = 0
            var end = -1
            for (i in start until content.length) {
                when (content[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            end = i
                            break
                        }
                    }
                }
            }
            if (end <= start) null else JSONObject(content.substring(start, end + 1))
        }.getOrNull()
    }

    // ---------------- 导入 ----------------

    private fun askImportMode(text: String) {
        val modes = arrayOf("覆盖（用文件替换现有记忆）", "合并（只加入新条目）", "追加（全部加到末尾）")
        MaterialAlertDialogBuilder(this)
            .setTitle("导入方式")
            .setItems(modes) { _, which ->
                val mode = when (which) {
                    0 -> MemoryStore.IMPORT_REPLACE
                    1 -> MemoryStore.IMPORT_MERGE
                    else -> MemoryStore.IMPORT_APPEND
                }
                thread(name = "whale-import") {
                    val n = runCatching { MemoryStore.importJson(applicationContext, text, mode) }.getOrDefault(-1)
                    runOnUiThread {
                        toast(if (n >= 0) "已写入 " + n + " 条" else "导入失败")
                        if (n > 0) reloadAll()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 小工具 ----------------

    private fun addChip(parent: LinearLayout, label: String, selected: Boolean, onClick: () -> Unit) {
        val tv = TextView(this)
        tv.text = label
        tv.textSize = 12f
        tv.gravity = Gravity.CENTER
        tv.setPadding(dp(12), dp(6), dp(12), dp(6))
        tv.background = ContextCompat.getDrawable(this, if (selected) R.drawable.bg_selected else R.drawable.bg_chip)
        tv.setTextColor(color(if (selected) R.color.accent else R.color.text_secondary))
        tv.setTypeface(Typeface.DEFAULT_BOLD)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.rightMargin = dp(8)
        parent.addView(tv, lp)
        tv.setOnClickListener {
            haptic(it)
            onClick()
        }
    }

    private fun knownCat(id: String): String {
        if (id.isBlank()) return MemoryCategory.MISC
        return if (categories.any { it.id == id }) id else MemoryCategory.MISC
    }

    private fun catName(id: String): String {
        val key = knownCat(id)
        return categories.firstOrNull { it.id == key }?.name ?: MemoryCategory.label(key)
    }

    private fun catColor(id: String): Int = when (knownCat(id)) {
        MemoryCategory.PATH -> color(R.color.accent_3)
        MemoryCategory.FACT -> color(R.color.accent_2)
        MemoryCategory.RISK -> color(R.color.danger)
        MemoryCategory.PREF -> color(R.color.warning)
        MemoryCategory.MISC -> color(R.color.text_secondary)
        else -> color(R.color.accent)
    }

    private fun categoryHint(): String {
        val candidate = categories.count { it.status == CategoryStore.STATUS_CANDIDATE }
        if (candidate <= 0) return ""
        return if (candidate >= 3) " · 候选 " + candidate + " 个（可整理）" else " · 候选 " + candidate + " 个"
    }

    private fun appLabel(pkg: String): String {
        if (pkg == MemoryStore.SCOPE_GLOBAL) return "通用"
        if (pkg.isBlank()) return "未知"
        appLabelCache[pkg]?.let { return it }
        val label = try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            pkg
        }
        appLabelCache[pkg] = label
        return label
    }

    private fun relTime(ts: Long): String {
        if (ts <= 0L) return "未知"
        val d = System.currentTimeMillis() - ts
        return when {
            d < 60_000L -> "刚刚"
            d < 3_600_000L -> (d / 60_000L).toString() + " 分钟前"
            d < 86_400_000L -> (d / 3_600_000L).toString() + " 小时前"
            d < 172_800_000L -> "昨天"
            d < 604_800_000L -> (d / 86_400_000L).toString() + " 天前"
            else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun fullTime(ts: Long): String =
        if (ts <= 0L) "未知" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

    private fun clockTime(ts: Long): String =
        if (ts <= 0L) "" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

    private fun dateLabel(ts: Long): String {
        val cal = java.util.Calendar.getInstance()
        val nowYear = cal.get(java.util.Calendar.YEAR)
        val nowDay = cal.get(java.util.Calendar.DAY_OF_YEAR)
        cal.timeInMillis = ts
        val year = cal.get(java.util.Calendar.YEAR)
        val day = cal.get(java.util.Calendar.DAY_OF_YEAR)
        return when {
            year == nowYear && day == nowDay -> "今天"
            year == nowYear && day == nowDay - 1 -> "昨天"
            year == nowYear -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun levelName(level: String): String = when (level) {
        "verified" -> "已验证"
        "observed" -> "观察"
        else -> "假设"
    }

    private fun levelColor(level: String): Int = when (level) {
        "verified" -> color(R.color.success)
        "observed" -> color(R.color.warning)
        else -> color(R.color.text_tertiary)
    }

    private fun exitReasonLabel(reason: String): String = when (reason) {
        "done" -> "完成"
        "manual_stop" -> "手动停止"
        "step_limit" -> "步数用尽"
        "no_progress" -> "没进展"
        "blocked" -> "被拦下"
        "error" -> "出错"
        "" -> "未知"
        else -> reason
    }

    private fun episodeState(ep: EpisodeRecorder.EpisodeSummary): String = when {
        !ep.ended -> "未结束"
        ep.exitReason == "manual_stop" -> "手动停止"
        ep.success || ep.exitReason == "done" -> "完成"
        ep.exitReason == "no_progress" -> "没进展"
        ep.exitReason == "blocked" -> "被拦下"
        ep.exitReason == "step_limit" -> "步数用尽"
        else -> "失败"
    }

    private fun episodeColor(ep: EpisodeRecorder.EpisodeSummary): Int = when {
        !ep.ended -> color(R.color.text_tertiary)
        ep.exitReason == "manual_stop" -> color(R.color.warning)
        ep.success || ep.exitReason == "done" -> color(R.color.success)
        else -> color(R.color.danger)
    }

    private fun kindLabel(kind: String): String = when (kind) {
        "memory" -> "长期记忆"
        "cases" -> "案例卡"
        "skills" -> "技能库"
        "categories" -> "分类表"
        else -> kind
    }

    private fun sizeText(bytes: Long): String = when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L -> bytes.toString() + " B"
        bytes < 1024L * 1024L -> (bytes / 1024L).toString() + " KB"
        else -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0)
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())

    private fun color(res: Int): Int = ContextCompat.getColor(this, res)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun copyText(text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("WhaleHand", text))
        toast("已复制")
    }
}

