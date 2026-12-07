package com.aitv.launcher.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityWordMatchBinding
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.growth.WordBank
import com.aitv.launcher.growth.WordSpeaker
import com.aitv.launcher.growth.WordStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome

/**
 * 单词消消乐：一屏最多 16 张卡片，中文和英文混着放。
 * 先选一张、再选另一张，是同一个单词的中英文就一起消掉；配错就红一下再放开重选。
 *
 * 词库来自开源项目 jinronga/english-words（见 [WordBank]），分小学 / 初中 / 高中 / 大学四段，
 * 每段再按年级或册次选，孩子可以按自己年级玩，也可以提前学高一段的。
 *
 * 配错的中英文对会按孩子记进 [WordStore]，右上角「错词 n」进去就是大模型按年级出的错词练习。
 */
class WordMatchActivity : BaseActivity() {

    /** 游戏页，手机上也横屏 */
    override val gameLandscape: Boolean = true

    private lateinit var binding: ActivityWordMatchBinding
    private val handler = Handler(Looper.getMainLooper())

    private class Card(
        val text: String,
        val pairId: Int,
        val chinese: Boolean,
        /** 英文卡片的音标，如 /ˈsaɪəns/；中文卡片和缺音标的词为空 */
        val ph: String = ""
    ) {
        var matched = false
        var selected = false
        var wrong = false
        var focused = false
        var view: TextView? = null
    }

    private val cards = ArrayList<Card>()
    private val roundEntries = ArrayList<WordBank.Entry>()
    private val stageChips = LinkedHashMap<String, TextView>()
    private val gradeChips = LinkedHashMap<String?, TextView>()
    private lateinit var mistakesChip: TextView
    private lateinit var scopeChip: TextView

    private var petId: String? = null
    private var selectedStage: String = WordBank.STAGE_PRIMARY
    private var selectedGrade: String? = null
    private var childGradeLabel: String = ""

    private var firstPick = -1
    private var matchedPairs = 0
    private var wrongCount = 0
    private var locked = false
    private var startedAt = 0L
    private var roundPairs = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWordMatchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()
        WordSpeaker.warm()

        binding.retryBtn.setOnClickListener { newRound() }
        binding.backBtn.setOnClickListener { finish() }

        petId = WordStore.currentPet()
        childGradeLabel = runCatching {
            QuizStore.children().firstOrNull()?.gradeLabel.orEmpty()
        }.getOrDefault("")
        selectedStage = WordBank.stageOfGrade(childGradeLabel) ?: WordBank.STAGE_PRIMARY
        selectedGrade = defaultGradeOf(selectedStage)

        buildTopBar()
        binding.gradeRow.visibility = View.GONE
        showScopeDialog(first = true)
    }

    /** 进来先弹选择框：学段 → 年级，选完才发牌。 */
    private fun showScopeDialog(first: Boolean) {
        StudyScopeDialog(
            this,
            "选择题库范围",
            WordBank.STAGES,
            null,
            { stage -> WordBank.grades(this, stage).map { it.name } },
            selectedStage,
            null,
            selectedGrade,
            showAllGrade = true,
            onConfirm = { stage, _, grade ->
                selectedStage = stage
                selectedGrade = grade
                paintChips()
                newRound()
            },
            onCancel = { if (first) finish() }
        ).show()
    }

    override fun onResume() {
        super.onResume()
        if (::mistakesChip.isInitialized) paintMistakesChip()
    }

    // ------------------------------------------------------------- 学段 / 年级

    private fun defaultGradeOf(stage: String): String? {
        val names = WordBank.grades(this, stage).map { it.name }
        return if (stage == WordBank.stageOfGrade(childGradeLabel) && names.contains(childGradeLabel)) {
            childGradeLabel
        } else {
            null
        }
    }

    /** 顶部一条：左端「学段 · 年级 ▾」打开选择框，右端错词本 */
    private fun buildTopBar() {
        val row = binding.stageRow
        row.removeAllViews()
        stageChips.clear()

        scopeChip = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            setPadding(dp(18f), 0, dp(18f), 0)
            focusScale(1.06f, 4f)
            setOnFocusChangeListener { _, _ -> paintChips() }
            setOnClickListener { showScopeDialog(first = false) }
        }
        scopeChip.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42f)
        )
        row.addView(scopeChip)

        // 右端：错词本入口
        row.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        mistakesChip = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            setPadding(dp(18f), 0, dp(18f), 0)
            focusScale(1.06f, 4f)
            setOnFocusChangeListener { _, _ -> paintChips() }
            setOnClickListener { openMistakes() }
        }
        mistakesChip.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42f)
        )
        row.addView(mistakesChip)
        paintMistakesChip()
        paintChips()
    }

    private fun buildGradeChips() {
        val row = binding.gradeRow
        row.removeAllViews()
        gradeChips.clear()

        val options = ArrayList<Pair<String?, String>>()
        options.add(null to "全部")
        WordBank.grades(this, selectedStage).forEach { options.add(it.name to it.name) }

        options.forEach { (value, label) ->
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                isFocusable = true
                isClickable = true
                defaultFocusHighlightEnabled = false
                setPadding(dp(16f), 0, dp(16f), 0)
                focusScale(1.06f, 4f)
                setOnFocusChangeListener { _, _ -> paintChips() }
                setOnClickListener {
                    if (selectedGrade != value) {
                        selectedGrade = value
                        paintChips()
                        newRound()
                    }
                }
            }
            chip.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)
            ).apply { setMargins(0, 0, dp(10f), 0) }
            gradeChips[value] = chip
            row.addView(chip)
        }
    }

    private fun paintChips() {
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val accentSoft = ContextCompat.getColor(this, R.color.light_selected_fill)
        val dim = ContextCompat.getColor(this, R.color.light_text_dim)
        val text = ContextCompat.getColor(this, R.color.light_text)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        val panel = ContextCompat.getColor(this, R.color.cream_panel)

        stageChips.forEach { (stage, chip) ->
            val on = stage == selectedStage
            chip.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(21f).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(dp(2f), accent)
                    }
                    chip.hasFocus() -> {
                        setColor(panel)
                        setStroke(dp(2f), dim)
                    }
                    else -> {
                        setColor(panel)
                        setStroke(dp(1f), stroke)
                    }
                }
            }
            chip.setTextColor(if (on) accent else if (chip.hasFocus()) text else dim)
        }

        gradeChips.forEach { (value, chip) ->
            val on = value == selectedGrade
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(19f).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(dp(2f), accent)
                    }
                    chip.hasFocus() -> {
                        setColor(panel)
                        setStroke(dp(2f), dim)
                    }
                    else -> {
                        setColor(panel)
                        setStroke(dp(1f), stroke)
                    }
                }
            }
            chip.setTextColor(if (on) accent else if (chip.hasFocus()) text else dim)
        }
        if (::mistakesChip.isInitialized) paintMistakesChip()
        if (::scopeChip.isInitialized) {
            scopeChip.text = "${selectedStage} · ${selectedGrade ?: "全部"}  ▾"
            scopeChip.background = GradientDrawable().apply {
                cornerRadius = dp(21f).toFloat()
                setColor(panel)
                setStroke(dp(2f), if (scopeChip.hasFocus()) accent else stroke)
            }
            scopeChip.setTextColor(if (scopeChip.hasFocus()) accent else text)
        }
    }

    private fun paintMistakesChip() {
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val dim = ContextCompat.getColor(this, R.color.light_text_dim)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        val panel = ContextCompat.getColor(this, R.color.cream_panel)
        val n = WordStore.count(petId)
        mistakesChip.text = if (n > 0) "错词 $n · 练习" else "错词本"
        mistakesChip.background = GradientDrawable().apply {
            cornerRadius = dp(21f).toFloat()
            setColor(panel)
            setStroke(dp(2f), if (mistakesChip.hasFocus()) accent else stroke)
        }
        mistakesChip.setTextColor(if (mistakesChip.hasFocus() || n > 0) accent else dim)
    }

    private fun openMistakes() {
        startActivity(
            Intent(this, WordQuizActivity::class.java)
                .putExtra(WordQuizActivity.EXTRA_STAGE, selectedStage)
                .putExtra(WordQuizActivity.EXTRA_GRADE, selectedGrade.orEmpty())
        )
    }

    // ------------------------------------------------------------- 开局

    private fun newRound() {
        handler.removeCallbacksAndMessages(null)
        binding.resultPanel.visibility = View.GONE
        binding.boardContainer.removeAllViews()
        cards.clear()
        roundEntries.clear()
        firstPick = -1
        matchedPairs = 0
        wrongCount = 0
        locked = false

        val pool = WordBank.entries(this, selectedStage, selectedGrade)
        val picked = ArrayList<WordBank.Entry>()
        val usedEn = HashSet<String>()
        val usedCn = HashSet<String>()

        fun take(entry: WordBank.Entry) {
            if (picked.size >= PAIRS) return
            if (!usedEn.add(entry.en.lowercase())) return
            if (!usedCn.add(entry.cn)) return
            picked.add(entry)
        }

        // 先把这一段里错过的词放几张进牌面，边玩边复习
        if (pool.isNotEmpty()) {
            val byEn = HashMap<String, WordBank.Entry>(pool.size * 2)
            pool.forEach { byEn[it.en.lowercase()] = it }
            WordStore.mistakes(petId, 20, selectedStage).shuffled().forEach { m ->
                if (picked.size < 3) byEn[m.en.lowercase()]?.let { take(it) }
            }
            pool.shuffled().forEach { if (picked.size < PAIRS) take(it) }
        }

        if (picked.isEmpty()) {
            binding.wordProgress.text = "词库为空"
            return
        }
        roundPairs = picked.size
        roundEntries.addAll(picked)
        picked.forEachIndexed { id, pair ->
            cards.add(Card(pair.cn, id, true, pair.ph))
            cards.add(Card(pair.en, id, false, pair.ph))
        }
        cards.shuffle()
        startedAt = SystemClock.elapsedRealtime()

        val cols = 4
        val rows = (cards.size + cols - 1) / cols
        var index = 0
        repeat(rows) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            repeat(cols) {
                val weight = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                if (index >= cards.size) {
                    // 牌数除不尽时补空位，保证每行四张对齐
                    row.addView(View(this), weight.apply { setMargins(dp(7f), dp(7f), dp(7f), dp(7f)) })
                    return@repeat
                }
                val card = cards[index]
                val cell = TextView(this).apply {
                    text = cardText(card)
                    gravity = Gravity.CENTER
                    textSize = if (card.text.length > 12) 16f else if (card.text.length > 9) 18f else 22f
                    isFocusable = true
                    isClickable = true
                    // 关掉系统那层灰焦点高亮，否则会盖在卡片底色上，红色/蓝色都变脏
                    defaultFocusHighlightEnabled = false
                    setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                    focusScale(1.03f, 4f)
                    setOnClickListener { pick(card) }
                    setOnFocusChangeListener { _, hasFocus ->
                        card.focused = hasFocus
                        paint(card)
                    }
                }
                card.view = cell
                paint(card)
                row.addView(cell, weight.apply { setMargins(dp(7f), dp(7f), dp(7f), dp(7f)) })
                index++
            }
            binding.boardContainer.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { setMargins(0, dp(2f), 0, dp(2f)) })
        }

        binding.wordProgress.text = "已消除 0/$roundPairs"
        updateSubtitle()
        // 结算面板刚收起时焦点可能还挂在已隐藏的按钮上，这里补一次，电视遥控直接能开玩
        binding.boardContainer.post { cards.firstOrNull()?.view?.requestFocus() }
        handler.postDelayed({
            if (isFinishing) return@postDelayed
            if (binding.boardContainer.findFocus() == null) {
                cards.firstOrNull { !it.matched }?.view?.requestFocus()
            }
        }, 140L)
    }

    private fun updateSubtitle() {
        val n = WordBank.entries(this, selectedStage, selectedGrade).size
        val gradeText = selectedGrade ?: "全部"
        binding.wordSubtitle.text =
            if (n > 0) "$selectedStage · $gradeText · $n 词 · 中英配对即消除" else "中文和英文配成一对就消失"
    }

    private fun gradeOfRound(): String =
        selectedGrade ?: (WordBank.grades(this, selectedStage).firstOrNull()?.name ?: "")

    // ------------------------------------------------------------- 选牌

    private fun pick(card: Card) {
        if (locked || card.matched) return

        // 点自己已经选中的那张：取消选择
        if (card.selected) {
            card.selected = false
            firstPick = -1
            paint(card)
            return
        }

        val first = cards.getOrNull(firstPick)
        if (first == null || first.matched) {
            card.selected = true
            firstPick = cards.indexOf(card)
            paint(card)
            // 选中英文卡就念一遍，孩子边玩边听
            if (!card.chinese) WordSpeaker.speak(card.text)
            return
        }

        card.selected = true
        paint(card)
        if (!card.chinese) WordSpeaker.speak(card.text)

        if (first.pairId == card.pairId && first.chinese != card.chinese) {
            matchedPairs++
            binding.wordProgress.text = "已消除 $matchedPairs/$roundPairs"
            handler.postDelayed({ if (!isFinishing) eliminate(first, card) }, 150L)
        } else {
            wrongCount++
            locked = true
            first.wrong = true
            card.wrong = true
            paint(first)
            paint(card)
            // 配错的两张牌都记一笔错词，回头大模型会按这些词出题
            listOf(first, card).forEach { recordMistake(it, correct = false) }
            paintMistakesChip()
            handler.postDelayed({
                if (isFinishing) return@postDelayed
                first.wrong = false
                first.selected = false
                card.wrong = false
                card.selected = false
                firstPick = -1
                locked = false
                paint(first)
                paint(card)
            }, 620L)
        }
    }

    private fun recordMistake(card: Card, correct: Boolean) {
        val entry = roundEntries.getOrNull(card.pairId) ?: return
        WordStore.record(
            petId = petId,
            stage = selectedStage,
            grade = gradeOfRound(),
            entry = entry,
            correct = correct
        )
    }

    private fun eliminate(a: Card, b: Card) {
        val green = ContextCompat.getColor(this, R.color.growth_green)
        val greenSoft = ContextCompat.getColor(this, R.color.growth_green_soft)
        var lostFocus = false
        listOf(a, b).forEach { card ->
            card.matched = true
            card.selected = false
            val view = card.view ?: return@forEach
            if (view.hasFocus()) lostFocus = true
            view.isClickable = false
            view.isFocusable = false
            view.background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(greenSoft)
                setStroke(dp(2f), green)
            }
            view.setTextColor(green)
            view.animate()
                .alpha(0f)
                .scaleX(0.82f)
                .scaleY(0.82f)
                .setDuration(220)
                .withEndAction { view.visibility = View.INVISIBLE }
                .start()
        }
        firstPick = -1
        locked = false
        // 配对成功再完整念一次这个单词，强化记忆
        listOf(a, b).firstOrNull { !it.chinese }?.let { WordSpeaker.speak(it.text) }
        // 配对了，把这对词在错词本里的「答对」记上一笔
        roundEntries.getOrNull(a.pairId)?.let { entry ->
            WordStore.record(petId, selectedStage, gradeOfRound(), entry, correct = true)
        }
        paintMistakesChip()

        if (matchedPairs >= roundPairs) {
            handler.postDelayed({ if (!isFinishing) finishRound() }, 460L)
        } else if (lostFocus) {
            binding.boardContainer.post {
                cards.firstOrNull { !it.matched }?.view?.requestFocus()
            }
        }
    }

    private fun finishRound() {
        val seconds = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
        binding.resultDetail.text = "用时 $seconds 秒 · 配错 $wrongCount 次"
        binding.resultPanel.visibility = View.VISIBLE
        binding.retryBtn.requestFocus()
        paintMistakesChip()
    }

    // ------------------------------------------------------------- 画卡片

    /** 英文卡片分两行：单词一行、音标一行（小一号、浅灰），中文卡片原样 */
    private fun cardText(card: Card): CharSequence {
        if (card.chinese || card.ph.isBlank()) return card.text
        val text = card.text + "\n" + card.ph
        val span = SpannableString(text)
        val start = card.text.length + 1
        span.setSpan(RelativeSizeSpan(0.6f), start, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(this, R.color.light_text_dim)),
            start, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return span
    }

    private fun paint(card: Card) {
        val view = card.view ?: return
        if (card.matched) return

        val textColor = ContextCompat.getColor(this, R.color.light_text)
        val blue = ContextCompat.getColor(this, R.color.growth_blue)
        val cream = ContextCompat.getColor(this, R.color.cream_panel)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val selectedFill = ContextCompat.getColor(this, R.color.light_selected_fill)
        val red = ContextCompat.getColor(this, R.color.growth_red)
        val redSoft = ContextCompat.getColor(this, R.color.growth_red_soft)

        val bg = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
        when {
            card.wrong -> {
                bg.setColor(redSoft)
                bg.setStroke(dp(3f), red)
            }
            card.selected -> {
                bg.setColor(selectedFill)
                bg.setStroke(dp(3f), accent)
            }
            card.focused -> {
                // 只是光标停在这张牌上：保持卡片本色，只加一圈蓝框
                bg.setColor(cream)
                bg.setStroke(dp(3f), accent)
            }
            else -> {
                bg.setColor(cream)
                bg.setStroke(dp(2f), stroke)
            }
        }
        view.background = bg
        view.setTextColor(if (card.chinese || card.selected || card.focused || card.wrong) textColor else blue)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        /** 一局 8 对，词库不足时用全部 */
        private const val PAIRS = 8
    }
}
