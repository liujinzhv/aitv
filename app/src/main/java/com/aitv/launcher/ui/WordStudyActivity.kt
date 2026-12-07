package com.aitv.launcher.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityWordStudyBinding
import com.aitv.launcher.growth.TextbookRepo
import com.aitv.launcher.growth.WordBank
import com.aitv.launcher.growth.WordSpeaker
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.toast

/**
 * 预习复习：一张卡片一个单词，按教材顺序（不是打乱）往下过。
 *
 * - 复习：过当前选的学段 / 年级，全学段也能整段过；
 * - 预习：自动跳下一册（本学段最后一册就跳到下一学段的第一册）。
 * - 例句来自开源项目 jinronga/english-words 的教材 md，按年级下载后缓存在本地，
 *   没下载或没网时只用内置词表的单词 + 音标 + 中文，照样能背。
 */
class WordStudyActivity : BaseActivity() {

    private lateinit var binding: ActivityWordStudyBinding

    private val subjectChips = LinkedHashMap<String, TextView>()
    private val stageChips = LinkedHashMap<String, TextView>()
    private val gradeChips = LinkedHashMap<String?, TextView>()
    private val modeChips = LinkedHashMap<String, TextView>()
    private lateinit var downloadChip: TextView
    private lateinit var scopeChip: TextView

    private var subject = SUBJECT_EN
    private var selectedStage = WordBank.STAGE_PRIMARY
    private var selectedGrade: String? = null
    private var mode = MODE_REVIEW

    private var targetStage = WordBank.STAGE_PRIMARY
    private var targetGrade: String? = null
    private var deck: List<WordBank.Entry> = emptyList()
    private var lessons: Map<String, TextbookRepo.Lesson> = emptyMap()
    private var index = 0
    private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWordStudyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()
        WordSpeaker.warm()

        selectedGrade = WordBank.grades(this, selectedStage).firstOrNull()?.name

        binding.studyPrev.setOnClickListener { step(-1) }
        binding.studyNext.setOnClickListener { step(1) }
        binding.studySpeak.setOnClickListener { speakCurrent() }
        binding.studyOpenBook.setOnClickListener { openOfficialBook() }

        buildModeRow()
        binding.studySubjectScroll.visibility = View.GONE
        binding.studyStageScroll.visibility = View.GONE
        binding.studyGradeScroll.visibility = View.GONE
        showScopeDialog(first = true)
    }

    /** 进来先弹选择框：学段 → 科目 → 年级，选完才开始预习复习 */
    private fun showScopeDialog(first: Boolean) {
        StudyScopeDialog(
            this,
            "选择预习复习范围",
            WordBank.STAGES,
            { stage -> subjectsFor(stage) },
            { stage -> WordBank.grades(this, stage).map { it.name } },
            selectedStage,
            subject,
            selectedGrade,
            showAllGrade = true,
            onConfirm = { stage, subj, grade ->
                selectedStage = stage
                subject = subj ?: SUBJECT_EN
                selectedGrade = grade
                index = 0
                rebuild()
            },
            onCancel = { if (first) finish() }
        ).show()
    }

    // ------------------------------------------------------------- 科目

    /** 英语以外的科目：本应用不内置教材原文，走官方免费电子课本 */
    private fun subjectsFor(stage: String): List<String> = when (stage) {
        WordBank.STAGE_PRIMARY -> listOf(
            SUBJECT_EN, "语文", "数学"
        )
        WordBank.STAGE_JUNIOR -> listOf(
            SUBJECT_EN, "语文", "数学", "物理", "化学", "生物", "历史", "地理", "道德与法治"
        )
        WordBank.STAGE_SENIOR -> listOf(
            SUBJECT_EN, "语文", "数学", "物理", "化学", "生物", "历史", "地理"
        )
        else -> listOf(SUBJECT_EN)
    }

    private fun buildSubjectChips() {
        val row = binding.studySubjectRow
        row.removeAllViews()
        subjectChips.clear()
        subjectsFor(selectedStage).forEach { name ->
            val chip = chip(name, 15f, dp(42f))
            chip.setOnClickListener {
                if (subject != name) {
                    subject = name
                    index = 0
                    rebuild()
                }
            }
            subjectChips[name] = chip
            row.addView(chip, chipParams(42f))
        }
        if (subject !in subjectsFor(selectedStage)) subject = SUBJECT_EN
    }

    // ------------------------------------------------------------- 选择器

    private fun buildStageChips() {
        val row = binding.studyStageRow
        row.removeAllViews()
        stageChips.clear()
        WordBank.STAGES.forEach { stage ->
            val chip = chip(stage, 15f, dp(42f))
            chip.setOnClickListener {
                if (selectedStage != stage) {
                    selectedStage = stage
                    selectedGrade = WordBank.grades(this, stage).firstOrNull()?.name
                    buildSubjectChips()
                    buildGradeChips()
                    rebuild()
                }
            }
            stageChips[stage] = chip
            row.addView(chip, chipParams(42f))
        }
    }

    private fun buildGradeChips() {
        val row = binding.studyGradeRow
        row.removeAllViews()
        gradeChips.clear()
        val options = ArrayList<Pair<String?, String>>()
        options.add(null to "全部")
        WordBank.grades(this, selectedStage).forEach { options.add(it.name to it.name) }
        options.forEach { (value, label) ->
            val chip = chip(label, 14f, dp(38f))
            chip.setOnClickListener {
                if (selectedGrade != value) {
                    selectedGrade = value
                    rebuild()
                }
            }
            gradeChips[value] = chip
            row.addView(chip, chipParams(38f))
        }
    }

    private fun buildModeRow() {
        val row = binding.studyModeRow
        row.removeAllViews()
        modeChips.clear()

        scopeChip = chip("", 15f, dp(42f))
        scopeChip.setOnClickListener { showScopeDialog(first = false) }
        row.addView(scopeChip, chipParams(42f))

        listOf(MODE_REVIEW to "复习", MODE_PREVIEW to "预习").forEach { (value, label) ->
            val chip = chip(label, 15f, dp(42f))
            chip.setOnClickListener {
                if (mode != value) {
                    mode = value
                    rebuild()
                }
            }
            modeChips[value] = chip
            row.addView(chip, chipParams(42f))
        }

        row.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        downloadChip = chip("下载教材", 15f, dp(42f))
        downloadChip.setOnClickListener { downloadTextbook() }
        row.addView(downloadChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42f)
        ))
    }

    private fun chip(label: String, size: Float, height: Int): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = size
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setPadding(dp(18f), 0, dp(18f), 0)
        focusScale(1.06f, 4f)
        setOnFocusChangeListener { _, _ -> paintChips() }
    }

    private fun chipParams(heightDp: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(heightDp))
            .apply { setMargins(0, 0, dp(10f), 0) }

    private fun paintChips() {
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val accentSoft = ContextCompat.getColor(this, R.color.light_selected_fill)
        val dim = ContextCompat.getColor(this, R.color.light_text_dim)
        val text = ContextCompat.getColor(this, R.color.light_text)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        val panel = ContextCompat.getColor(this, R.color.cream_panel)

        fun paint(c: TextView, on: Boolean, radius: Float) {
            c.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            c.background = GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(dp(2f), accent)
                    }
                    c.hasFocus() -> {
                        setColor(panel)
                        setStroke(dp(2f), dim)
                    }
                    else -> {
                        setColor(panel)
                        setStroke(dp(1f), stroke)
                    }
                }
            }
            c.setTextColor(if (on) accent else if (c.hasFocus()) text else dim)
        }

        subjectChips.forEach { (name, c) -> paint(c, name == subject, 21f) }
        stageChips.forEach { (stage, c) -> paint(c, stage == selectedStage, 21f) }
        gradeChips.forEach { (value, c) -> paint(c, value == selectedGrade, 19f) }
        modeChips.forEach { (value, c) -> paint(c, value == mode, 21f) }
        if (::scopeChip.isInitialized) {
            paint(scopeChip, false, 21f)
            scopeChip.text = buildString {
                append(selectedStage)
                if (subject != SUBJECT_EN) append(" · ").append(subject)
                append(" · ").append(selectedGrade ?: "全部")
                append("  ▾")
            }
        }
        if (::downloadChip.isInitialized) {
            paint(downloadChip, false, 21f)
            downloadChip.text = when {
                downloading -> "下载中…"
                TextbookRepo.isCached(this, targetStage, targetGrade) -> "教材已缓存"
                else -> "下载教材"
            }
        }

        val english = subject == SUBJECT_EN
        binding.studyGradeScroll.visibility = View.GONE
        binding.studyModeRow.visibility = View.VISIBLE
        modeChips.values.forEach { it.visibility = if (english) View.VISIBLE else View.GONE }
        if (::downloadChip.isInitialized) downloadChip.visibility = if (english) View.VISIBLE else View.GONE
        binding.studyPrev.visibility = if (english) View.VISIBLE else View.GONE
        binding.studyNext.visibility = if (english) View.VISIBLE else View.GONE
        binding.studySpeak.visibility = if (english) View.VISIBLE else View.GONE
        binding.studyOpenBook.visibility = if (english) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------- 词表

    private fun rebuild() {
        if (subject != SUBJECT_EN) {
            targetStage = selectedStage
            targetGrade = selectedGrade
            deck = emptyList()
            index = 0
            paintChips()
            renderSubjectPage()
            return
        }
        val pair = when (mode) {
            MODE_PREVIEW -> previewTarget()
            else -> selectedStage to selectedGrade
        }
        targetStage = pair.first
        targetGrade = pair.second

        deck = runCatching { WordBank.entries(this, targetStage, targetGrade) }.getOrDefault(emptyList())
        lessons = TextbookRepo.load(this, targetStage, targetGrade)
        index = 0
        paintChips()
        render()
    }

    /** 非英语科目：提示走官方免费电子课本（正版全文） */
    private fun renderSubjectPage() {
        binding.studyWord.text = subject
        binding.studyPhonetic.visibility = View.GONE
        binding.studyChinese.text = "$selectedStage · ${booksHint(selectedStage)}"
        binding.studyExample.text =
            "教材原文在官方免费电子课本里。点下方「打开电子课本」，按学段—学科—年级选到本册，就能逐页看整本教材。"
        binding.studyExampleCn.text =
            "来源：国家中小学智慧教育平台（教育部，免费正版）。需要联网打开，首次进入可能要在页面里登录。"
        binding.studyExampleCn.visibility = View.VISIBLE
        binding.studyProgress.text = ""
        binding.studySubtitle.text = "官方电子课本"
        paintChips()
    }

    private fun booksHint(stage: String): String = when (stage) {
        WordBank.STAGE_PRIMARY -> "语文 / 数学等，人教版、部编版"
        WordBank.STAGE_JUNIOR -> "语数理化生史地政，人教版"
        WordBank.STAGE_SENIOR -> "语数理化生史地，人教A版等"
        else -> "暂只提供英语"
    }

    private fun openOfficialBook() {
        val intent = Intent(this, BrowserActivity::class.java)
            .putExtra(BrowserActivity.EXTRA_URL, OFFICIAL_BOOK_URL)
        runCatching { startActivity(intent) }
            .onFailure { toast("没有可用的浏览器页面") }
    }

    /** 预习：本年级之后的下一册；本学段读完就去下一学段的第一册 */
    private fun previewTarget(): Pair<String, String?> {
        val grades = WordBank.grades(this, selectedStage).map { it.name }
        val base = selectedGrade ?: grades.firstOrNull()
        val at = grades.indexOf(base)
        if (at >= 0 && at + 1 < grades.size) return selectedStage to grades[at + 1]
        val stageAt = WordBank.STAGES.indexOf(selectedStage)
        val nextStage = WordBank.STAGES.getOrNull(stageAt + 1) ?: return selectedStage to null
        return nextStage to WordBank.grades(this, nextStage).firstOrNull()?.name
    }

    private fun render() {
        val entry = deck.getOrNull(index)
        if (entry == null) {
            binding.studyWord.text = "这一册没有词了"
            binding.studyPhonetic.visibility = View.GONE
            binding.studyChinese.text = if (mode == MODE_PREVIEW) "已经到最后一册，先复习吧" else "换个年级看看"
            binding.studyExample.text = ""
            binding.studyExampleCn.visibility = View.GONE
            binding.studyProgress.text = ""
            binding.studySubtitle.text = ""
            paintChips()
            return
        }

        val lesson = lessons[entry.en.lowercase()]
        binding.studyWord.text = entry.en
        val ph = entry.ph.ifBlank { lesson?.ph.orEmpty() }
        binding.studyPhonetic.text = ph
        binding.studyPhonetic.visibility = if (ph.isBlank()) View.GONE else View.VISIBLE
        binding.studyChinese.text = entry.cn

        val example = lesson?.example.orEmpty()
        val exampleCn = lesson?.exampleCn.orEmpty()
        binding.studyExample.text = when {
            example.isNotBlank() -> example
            !TextbookRepo.hasBook(targetStage, targetGrade) -> "这一册在开源教材里没有例句"
            TextbookRepo.isCached(this, targetStage, targetGrade) -> "教材里没有这个词的例句"
            else -> "教材例句还没下载，点右上「下载教材」"
        }
        binding.studyExampleCn.text = exampleCn
        binding.studyExampleCn.visibility = if (exampleCn.isBlank()) View.GONE else View.VISIBLE

        binding.studyProgress.text = "${index + 1}/${deck.size}"
        binding.studySubtitle.text = buildString {
            append(if (mode == MODE_PREVIEW) "预习" else "复习")
            append(" · ").append(targetStage).append(" ").append(targetGrade ?: "全部")
            append(" · ").append(deck.size).append(" 词")
            if (TextbookRepo.isCached(this@WordStudyActivity, targetStage, targetGrade)) {
                append(" · 教材例句已缓存")
            }
        }
        paintChips()
        speakCurrent()
    }

    private fun step(delta: Int) {
        if (deck.isEmpty()) return
        index = (index + delta + deck.size) % deck.size
        render()
    }

    private fun speakCurrent() {
        deck.getOrNull(index)?.let { WordSpeaker.speak(it.en) }
    }

    private fun downloadTextbook() {
        if (downloading) return
        if (!TextbookRepo.hasBook(targetStage, targetGrade)) {
            toast("先在年级里选一册（“全部”不能下载）")
            return
        }
        downloading = true
        paintChips()
        TextbookRepo.download(this, targetStage, targetGrade) { ok, message ->
            if (isFinishing) return@download
            downloading = false
            toast(message)
            if (ok) rebuild() else paintChips()
        }
    }

    companion object {
        private const val MODE_REVIEW = "复习"
        private const val MODE_PREVIEW = "预习"
        private const val SUBJECT_EN = "英语"
        private const val OFFICIAL_BOOK_URL = "https://basic.smartedu.cn/tchMaterial"
    }
}
