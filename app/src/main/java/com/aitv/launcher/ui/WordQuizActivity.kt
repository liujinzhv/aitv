package com.aitv.launcher.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityWordQuizBinding
import com.aitv.launcher.growth.WordBank
import com.aitv.launcher.growth.WordQuizAi
import com.aitv.launcher.growth.WordSpeaker
import com.aitv.launcher.growth.WordStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome

/**
 * 错词练习：拿这个孩子单词消消乐里配错过的词，交给大模型按年级出四选一小题；
 * 模型不可用时就地拼「选中文意思」的题，保证离线也能复习。
 *
 * 答完每题都会回写错词本：答对 right+1，答错 wrong+1，下次还会优先出现在题里。
 */
class WordQuizActivity : BaseActivity() {

    override val gameLandscape: Boolean = true

    private lateinit var binding: ActivityWordQuizBinding
    private var questions: List<WordQuizAi.Question> = emptyList()
    private var optionViews: List<TextView> = emptyList()
    private var index = 0
    private var correctCount = 0
    private var answered = false
    private var petId: String? = null
    private var stage = "小学"
    private var gradeLabel = ""
    private var mistakes: List<WordStore.Mistake> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWordQuizBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()
        WordSpeaker.warm()

        petId = WordStore.currentPet()
        stage = intent.getStringExtra(EXTRA_STAGE)?.takeIf { it.isNotBlank() } ?: "小学"
        gradeLabel = intent.getStringExtra(EXTRA_GRADE).orEmpty()

        binding.quizBack.setOnClickListener { finish() }
        binding.quizDone.setOnClickListener { finish() }
        binding.quizNext.setOnClickListener { goNext() }
        binding.quizAgain.setOnClickListener { load() }

        load()
    }

    // ------------------------------------------------------------- 出题

    private fun load() {
        binding.quizResult.visibility = View.GONE
        binding.quizOptions.removeAllViews()
        binding.quizQuestion.text = ""
        binding.quizProgress.text = ""
        binding.quizNext.visibility = View.GONE
        binding.quizHint.text = ""
        index = 0
        correctCount = 0
        answered = false
        questions = emptyList()

        mistakes = WordStore.mistakes(petId, 12)
        if (mistakes.isEmpty()) {
            binding.quizStatus.text = "还没有错词记录。先去玩一局单词消消乐，配错的词会自动记到这里。"
            binding.quizSubtitle.text = "错词会按年级整理，交给大模型出题"
            return
        }
        val gradeText = gradeLabel.ifBlank { stage }
        binding.quizStatus.text = "正在按 $gradeText 和 ${mistakes.size} 个错词出题…"
        binding.quizSubtitle.text = "$gradeText · ${mistakes.size} 个错词 · 四选一"

        val count = mistakes.size.coerceIn(2, MAX_COUNT)
        WordQuizAi.generate(gradeLabel, stage, mistakes, count) { qs, fromAi, note ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                questions = qs
                binding.quizHint.text = note
                if (qs.isEmpty()) {
                    binding.quizStatus.text = "出题失败，稍后再试；错词已经记下来了。"
                } else {
                    binding.quizStatus.text =
                        if (fromAi) "按 $gradeText 的错词出题，答对会减少它的错误次数" else note
                    render()
                }
            }
        }
    }

    // ------------------------------------------------------------- 渲染

    private fun render() {
        val q = questions.getOrNull(index) ?: return
        answered = false
        binding.quizQuestion.text = q.q
        binding.quizProgress.text = "${index + 1}/${questions.size}"
        binding.quizNext.visibility = View.GONE
        binding.quizHint.text = ""

        binding.quizOptions.removeAllViews()
        optionViews = emptyList()
        val cols = 2
        val views = ArrayList<TextView>()
        val rows = (q.options.size + cols - 1) / cols
        var cursor = 0
        repeat(rows) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            repeat(cols) {
                val weight = LinearLayout.LayoutParams(0, dp(58f), 1f)
                if (cursor >= q.options.size) {
                    row.addView(View(this), weight.apply { setMargins(dp(7f), dp(7f), dp(7f), dp(7f)) })
                    return@repeat
                }
                val optionIndex = cursor
                val label = q.options[optionIndex]
                val view = TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    textSize = if (label.length > 14) 15f else 17f
                    isFocusable = true
                    isClickable = true
                    defaultFocusHighlightEnabled = false
                    setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                    focusScale(1.03f, 4f)
                    setOnClickListener { answer(optionIndex) }
                    setOnFocusChangeListener { _, _ -> paintOptions() }
                }
                views.add(view)
                row.addView(view, weight.apply { setMargins(dp(7f), dp(7f), dp(7f), dp(7f)) })
                cursor++
            }
            binding.quizOptions.addView(row)
        }
        optionViews = views
        paintOptions()
        binding.quizOptions.post {
            val firstFocusable = optionViews.firstOrNull()
            if (!binding.root.isInTouchMode) firstFocusable?.requestFocus()
        }
    }

    private fun paintOptions() {
        val q = questions.getOrNull(index) ?: return
        optionViews.forEachIndexed { i, view ->
            val correct = i == q.answer
            val picked = answered && view.isSelected
            view.background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                when {
                    answered && correct -> {
                        setColor(ContextCompat.getColor(this@WordQuizActivity, R.color.growth_green_soft))
                        setStroke(dp(3f), ContextCompat.getColor(this@WordQuizActivity, R.color.growth_green))
                    }
                    answered && picked -> {
                        setColor(ContextCompat.getColor(this@WordQuizActivity, R.color.growth_red_soft))
                        setStroke(dp(3f), ContextCompat.getColor(this@WordQuizActivity, R.color.growth_red))
                    }
                    view.hasFocus() -> {
                        setColor(ContextCompat.getColor(this@WordQuizActivity, R.color.cream_panel))
                        setStroke(dp(3f), ContextCompat.getColor(this@WordQuizActivity, R.color.light_accent))
                    }
                    else -> {
                        setColor(ContextCompat.getColor(this@WordQuizActivity, R.color.cream_panel))
                        setStroke(dp(2f), ContextCompat.getColor(this@WordQuizActivity, R.color.cream_stroke))
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- 答题

    private fun answer(picked: Int) {
        if (answered) return
        answered = true
        val q = questions.getOrNull(index) ?: return
        optionViews.getOrNull(picked)?.isSelected = true
        val ok = picked == q.answer
        if (ok) correctCount++
        paintOptions()

        // 回写错词本：模型出来的题可能没带 en，用中文兜底找
        val hit = mistakes.firstOrNull { it.en.equals(q.en, ignoreCase = true) }
            ?: mistakes.firstOrNull { it.cn == q.cn }
        if (hit != null) {
            WordStore.record(
                petId = petId,
                stage = hit.stage.ifBlank { stage },
                grade = hit.grade.ifBlank { gradeLabel },
                entry = WordBank.Entry(cn = hit.cn, en = hit.en),
                correct = ok
            )
        }
        val word = hit?.en ?: q.en
        val ph = phoneticOf(word)
        val wordText = if (ph.isBlank()) word else "$word  $ph"
        binding.quizHint.text = if (ok) "答对了：$wordText = ${hit?.cn ?: q.cn}" else
            "正确答案：${q.options.getOrNull(q.answer).orEmpty()} · $wordText"
        if (word.isNotBlank()) WordSpeaker.speak(word)
        binding.quizNext.visibility = View.VISIBLE
        binding.quizNext.text = if (index + 1 >= questions.size) "看结果" else "下一题"
        binding.quizNext.post { binding.quizNext.requestFocus() }
    }

    /** 按当前学段查音标，词库没收录就返回空串 */
    private fun phoneticOf(en: String): String =
        WordBank.entries(this, stage, null).firstOrNull { it.en.equals(en, ignoreCase = true) }?.ph.orEmpty()

    private fun goNext() {
        if (!answered) return
        if (index + 1 >= questions.size) {
            finishRound()
            return
        }
        index++
        render()
    }

    private fun finishRound() {
        binding.quizResultDetail.text = "答对 $correctCount/${questions.size} 题 · 共 ${mistakes.size} 个错词在复习"
        binding.quizResult.visibility = View.VISIBLE
        binding.quizAgain.requestFocus()
    }

    companion object {
        const val EXTRA_STAGE = "stage"
        const val EXTRA_GRADE = "grade"
        private const val MAX_COUNT = 5
    }
}
