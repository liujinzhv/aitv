package com.aitv.launcher.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityWordMatchBinding
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.growth.WordBank
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome

/**
 * 单词消消乐：一屏最多 16 张卡片，中文和英文混着放。
 * 先选一张、再选另一张，是同一个单词的中英文就一起消掉；配错就红一下再放开重选。
 * 全部消完显示用时和配错次数，可以直接再来一局。
 *
 * 词库来自开源项目 jinronga/english-words 的人教版小学英语词表（三~六年级，见 [WordBank]），
 * 顶部可以切年级，「综合」把所有年级混在一起抽。
 */
class WordMatchActivity : BaseActivity() {

    /** 游戏页，手机上也横屏 */
    override val gameLandscape: Boolean = true

    private lateinit var binding: ActivityWordMatchBinding
    private val handler = Handler(Looper.getMainLooper())

    private class Card(
        val text: String,
        val pairId: Int,
        val chinese: Boolean
    ) {
        var matched = false
        var selected = false
        var wrong = false
        var focused = false
        var view: TextView? = null
    }

    private val cards = ArrayList<Card>()
    private val gradeChips = LinkedHashMap<String?, TextView>()
    private var selectedGrade: String? = null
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

        binding.retryBtn.setOnClickListener { newRound() }
        binding.backBtn.setOnClickListener { finish() }

        selectedGrade = defaultGrade()
        buildGradeChips()
        newRound()
    }

    // ------------------------------------------------------------- 年级

    /** 有小朋友档案且年级落在三~六年级就用他的年级，否则综合 */
    private fun defaultGrade(): String? {
        val names = WordBank.grades(this).map { it.name }
        val child = runCatching { QuizStore.children().firstOrNull() }.getOrNull()
        val label = child?.gradeLabel
        return if (label != null && names.contains(label)) label else null
    }

    private fun buildGradeChips() {
        val row = binding.gradeRow
        row.removeAllViews()
        gradeChips.clear()
        val grades = WordBank.grades(this)

        val options = ArrayList<Pair<String?, String>>()
        options.add(null to "综合")
        grades.forEach { options.add(it.name to it.name) }

        options.forEach { (value, label) ->
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 15f
                isFocusable = true
                isClickable = true
                defaultFocusHighlightEnabled = false
                setPadding(dp(20f), 0, dp(20f), 0)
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
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)
            ).apply { setMargins(0, 0, dp(12f), 0) }
            gradeChips[value] = chip
            row.addView(chip)
        }
        paintChips()
        updateSubtitle()
    }

    private fun updateSubtitle() {
        val n = WordBank.entries(this, selectedGrade).size
        val name = selectedGrade ?: "综合"
        binding.wordSubtitle.text =
            if (n > 0) "人教版 PEP · $name · $n 词 · 中英配对即消除" else "中文和英文配成一对就消失"
    }

    private fun paintChips() {
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val accentSoft = ContextCompat.getColor(this, R.color.light_selected_fill)
        val dim = ContextCompat.getColor(this, R.color.light_text_dim)
        val text = ContextCompat.getColor(this, R.color.light_text)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        gradeChips.forEach { (value, chip) ->
            val on = value == selectedGrade
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(22f).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(dp(2f), accent)
                    }
                    chip.hasFocus() -> {
                        // 光标停在这个年级上：底色不变，框加粗一点，能看出选到哪了
                        setColor(ContextCompat.getColor(this@WordMatchActivity, R.color.cream_panel))
                        setStroke(dp(2f), dim)
                    }
                    else -> {
                        setColor(ContextCompat.getColor(this@WordMatchActivity, R.color.cream_panel))
                        setStroke(dp(1f), stroke)
                    }
                }
            }
            chip.setTextColor(if (on) accent else if (chip.hasFocus()) text else dim)
        }
    }

    // ------------------------------------------------------------- 开局

    private fun newRound() {
        handler.removeCallbacksAndMessages(null)
        binding.resultPanel.visibility = View.GONE
        binding.boardContainer.removeAllViews()
        cards.clear()
        firstPick = -1
        matchedPairs = 0
        wrongCount = 0
        locked = false

        val pool = WordBank.entries(this, selectedGrade)
        val picked = pool.shuffled().take(PAIRS)
        if (picked.isEmpty()) {
            binding.wordProgress.text = "词库为空"
            return
        }
        roundPairs = picked.size
        picked.forEachIndexed { id, pair ->
            cards.add(Card(pair.cn, id, true))
            cards.add(Card(pair.en, id, false))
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
                    val gap = View(this)
                    row.addView(gap, weight.apply { setMargins(dp(7f), dp(7f), dp(7f), dp(7f)) })
                    return@repeat
                }
                val card = cards[index]
                val cell = TextView(this).apply {
                    text = card.text
                    gravity = Gravity.CENTER
                    textSize = if (card.text.length > 9) 18f else 22f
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
            return
        }

        card.selected = true
        paint(card)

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
    }

    // ------------------------------------------------------------- 画卡片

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
