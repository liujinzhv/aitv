package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityQuizBinding
import com.aitv.launcher.growth.FarmStore
import com.aitv.launcher.growth.QuizAi
import com.aitv.launcher.growth.QuizBank
import com.aitv.launcher.growth.QuizChild
import com.aitv.launcher.growth.QuizQuestion
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 知识挑战：选孩子 → 选科目 → 大模型按年级和欠缺知识点出 10 道题 →
 * 一题一题答 → 出结果 → 大模型分析欠缺知识点并存进 sqlite，下一轮出题会参考。
 */
class QuizActivity : BaseActivity() {

    private lateinit var binding: ActivityQuizBinding
    private val handler = Handler(Looper.getMainLooper())

    private var children: List<QuizChild> = emptyList()
    private var selectedChild: QuizChild? = null
    private var subject: String = "语文"

    private var questions: List<QuizQuestion> = emptyList()
    private var index = 0
    private var correctCount = 0
    private var wrongList = ArrayList<Pair<String, String>>()
    /** 本轮开始时还开着的欠缺知识点；答对就关掉，这里记下来在结果页展示 */
    private var weakAtStart: Set<String> = emptySet()
    private var mastered = ArrayList<String>()
    private var asking = false
    /** 出题请求序号：超时兜底后，晚到的大模型结果不能再覆盖题目 */
    private var genSeq = 0
    /** 结果页刚出现时短暂吞掉 OK，防止多按一下就把页面重新出题 / 退回上一页 */
    private var suppressClickUntil = 0L
    private val genTimeout = Runnable {
        if (!asking) return@Runnable
        val child = selectedChild ?: return@Runnable
        asking = false
        genSeq++
        questions = QuizAi.fallback(child.grade, subject, COUNT)
        index = 0
        correctCount = 0
        wrongList.clear()
        toast("大模型有点慢，先用离线题库出题")
        if (questions.isEmpty()) {
            binding.questionText.text = "没拿到题目，请检查大模型设置后再试"
            binding.startPanel.visibility = View.VISIBLE
            binding.questionPanel.visibility = View.GONE
        } else {
            showQuestion()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQuizBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        children = QuizStore.childrenOrPets()
        selectedChild = children.filter { it.grade > 0 }.maxByOrNull { it.grade } ?: children.firstOrNull()

        binding.startBtn.setOnClickListener { begin() }
        binding.retryBtn.setOnClickListener { begin() }
        binding.backBtn.setOnClickListener { finish() }

        buildStartPanel()
    }

    override fun onResume() {
        super.onResume()
        children = QuizStore.childrenOrPets()
        if (binding.startPanel.visibility == View.VISIBLE) {
            selectedChild = selectedChild?.let { old -> children.firstOrNull { it.petId == old.petId } }
                ?: children.filter { it.grade > 0 }.maxByOrNull { it.grade }
                ?: children.firstOrNull()
            buildStartPanel()
        }
    }

    // ------------------------------------------------------------- 开始页

    private fun buildStartPanel() {
        binding.startPanel.visibility = View.VISIBLE
        binding.questionPanel.visibility = View.GONE
        binding.resultPanel.visibility = View.GONE
        binding.quizProgress.text = ""

        binding.childRow.removeAllViews()
        if (children.isEmpty()) {
            binding.childLabel.text = "还没有孩子"
            binding.startTip.text = "先去家长设置里添加宠物，并设置孩子的年级，再回来挑战。"
            binding.startBtn.text = "去家长设置"
            binding.startBtn.setOnClickListener {
                startActivity(Intent(this, ParentGrowthActivity::class.java))
            }
            return
        }
        binding.childLabel.text = "这次谁来挑战"
        binding.startBtn.text = "开始挑战 · 10 道题"
        binding.startBtn.setOnClickListener { begin() }

        children.forEach { child ->
            val chip = chipView(
                "${child.name} · ${if (child.grade > 0) child.gradeLabel else "未设年级"}"
            )
            chip.isSelected = child.petId == selectedChild?.petId
            chip.setOnClickListener {
                selectedChild = child
                refreshChildChips()
            }
            binding.childRow.addView(chip, chipParams())
        }
        refreshChildChips()

        binding.subjectRow.removeAllViews()
        QuizBank.SUBJECTS.forEach { name ->
            val chip = chipView(name)
            chip.isSelected = name == subject
            chip.setOnClickListener {
                subject = name
                refreshSubjectChips()
            }
            binding.subjectRow.addView(chip, chipParams())
        }
        refreshSubjectChips()

        val gradeLabel = selectedChild?.let { if (it.grade > 0) it.gradeLabel else "还没设置年级" }.orEmpty()
        binding.startTip.text = buildString {
            if (selectedChild?.grade == 0) {
                append("这个孩子还没设置年级，请家长在「家长设置」里设置；每到 6 月 30 日会自动升一个年级。\n")
            } else {
                val weak = selectedChild?.let { QuizStore.weak(it.petId, subject).size } ?: 0
                append("按 $gradeLabel 的知识点出 10 道题，答完会总结欠缺的知识点，下一轮重点练这些。\n")
                if (weak > 0) append("这一科现在有 $weak 个待练的欠缺知识点，答对就会自动划掉，再答错会重新打开。\n")
                else append("练会的欠缺知识点会自动划掉，下一轮不再考；要是又答错了会重新加回来。\n")
            }
            append("题目和知识点只在本机和家里的大模型之间传递，不带孩子姓名。")
        }
        binding.startBtn.requestFocus()
    }

    private fun refreshChildChips() {
        for (i in 0 until binding.childRow.childCount) {
            binding.childRow.getChildAt(i).isSelected = i < children.size && children[i].petId == selectedChild?.petId
        }
    }

    private fun refreshSubjectChips() {
        for (i in 0 until binding.subjectRow.childCount) {
            binding.subjectRow.getChildAt(i).isSelected = i < QuizBank.SUBJECTS.size && QuizBank.SUBJECTS[i] == subject
        }
    }

    private fun chipView(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.light_text))
        background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
        isFocusable = true
        isClickable = true
        setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
        focusScale(1.02f, 3f)
    }

    private fun chipParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52f)).apply {
            setMargins(dp(4f), dp(2f), dp(8f), dp(2f))
        }

    // ------------------------------------------------------------- 出题

    private fun begin() {
        val child = selectedChild ?: return
        if (child.grade <= 0) {
            toast("请家长先在「家长设置」里设置这个孩子的年级")
            return
        }
        if (asking) return
        asking = true
        genSeq++
        val mySeq = genSeq
        binding.startPanel.visibility = View.GONE
        binding.resultPanel.visibility = View.GONE
        binding.questionPanel.visibility = View.VISIBLE
        binding.optionList.removeAllViews()
        binding.feedback.text = ""
        binding.quizProgress.text = ""
        binding.questionText.text = "正在按 ${child.gradeLabel}$subject 出题…"
        // 大模型 30 秒还没回，就直接用离线题库，免得页面一直空着像“卡住了”
        handler.removeCallbacks(genTimeout)
        handler.postDelayed(genTimeout, 30000L)
        handler.postDelayed({
            if (asking && genSeq == mySeq && !isFinishing) {
                binding.questionText.text = "正在按 ${child.gradeLabel}$subject 出题…\n大模型正在思考，最多等 30 秒，等太久会先用离线题库。"
            }
        }, 5000L)

        val points = QuizBank.points(child.grade, subject)
        val weak = QuizStore.weak(child.petId, subject).map { it.point }
        weakAtStart = weak.toSet()
        mastered.clear()
        QuizAi.generateFor(child.grade, subject, points, weak, COUNT) { result ->
            runOnUiThread {
                if (mySeq != genSeq) return@runOnUiThread
                handler.removeCallbacks(genTimeout)
                asking = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                questions = result.questions
                index = 0
                correctCount = 0
                wrongList.clear()
                if (questions.isEmpty()) {
                    binding.questionText.text = "没拿到题目，请检查大模型设置后再试"
                    binding.startPanel.visibility = View.VISIBLE
                    binding.questionPanel.visibility = View.GONE
                    return@runOnUiThread
                }
                if (result.note.isNotBlank()) toast(result.note)
                showQuestion()
            }
        }
    }

    private fun showQuestion() {
        if (index >= questions.size) {
            finishRound()
            return
        }
        val q = questions[index]
        binding.quizProgress.text = "第 ${index + 1}/${questions.size} 题"
        binding.quizSubtitle.text = "${selectedChild?.gradeLabel ?: ""}$subject · 知识点：${q.kp}"
        binding.questionText.text = q.q
        binding.feedback.text = ""
        binding.optionList.removeAllViews()
        val letters = arrayOf("A", "B", "C", "D")
        q.options.forEachIndexed { i, option ->
            val view = TextView(this).apply {
                text = "${letters.getOrElse(i) { "" }}. $option"
                textSize = 20f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(ContextCompat.getColor(context, R.color.light_text))
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
                isFocusable = true
                isClickable = true
                setPadding(dp(26f), dp(14f), dp(22f), dp(14f))
                focusScale(1.01f, 3f)
                setOnClickListener { answer(i) }
            }
            binding.optionList.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(62f)
            ).apply { setMargins(0, dp(4f), 0, dp(4f)) })
            if (i == 0) view.requestFocus()
        }
    }

    private fun answer(selected: Int) {
        val q = questions.getOrNull(index) ?: return
        val child = selectedChild ?: return
        val correct = selected == q.answer
        if (correct) {
            correctCount++
            if (q.kp in weakAtStart && q.kp !in mastered) mastered.add(q.kp)
        } else {
            wrongList.add(q.q to q.kp)
            mastered.remove(q.kp)
        }
        QuizStore.record(child.petId, subject, q.kp, correct)

        // 锁定选项，避免连点
        for (i in 0 until binding.optionList.childCount) {
            binding.optionList.getChildAt(i).setOnClickListener(null)
            binding.optionList.getChildAt(i).isClickable = false
        }
        val letters = arrayOf("A", "B", "C", "D")
        binding.feedback.text = if (correct) {
            "答对了"
        } else {
            "答错了，正确答案是 ${letters.getOrElse(q.answer) { "" }}"
        }
        binding.feedback.setTextColor(
            ContextCompat.getColor(this, if (correct) R.color.growth_green else R.color.growth_red)
        )
        index++
        handler.postDelayed({ if (!isFinishing) showQuestion() }, 900L)
    }

    // ------------------------------------------------------------- 结果

    private fun finishRound() {
        val child = selectedChild ?: return
        binding.questionPanel.visibility = View.GONE
        binding.resultPanel.visibility = View.VISIBLE
        binding.quizProgress.text = ""
        val total = questions.size
        binding.quizSubtitle.text = "${child.gradeLabel}$subject"
        binding.resultScore.text = "答对 $correctCount / $total"
        binding.resultDetail.text = buildString {
            append("本次知识点：${questions.map { it.kp }.distinct().take(5).joinToString("、")}\n")
            if (wrongList.isEmpty()) {
                append("全对，这一科目这次没有发现问题。")
            } else {
                append("错题：\n")
                wrongList.take(5).forEach { (q, kp) ->
                    append("· 「${kp}」 ${if (q.length > 32) q.take(32) + "…" else q}\n")
                }
            }
            if (mastered.isNotEmpty()) {
                append("\n这次攻克的欠缺知识点（已划掉，下轮不再考）：${mastered.joinToString("、")}")
            }
        }
        binding.resultAi.text = "正在分析欠缺的知识点…"
        // 结果页刚出来这 1.5 秒里吞掉 OK：孩子答完最后一题手上常多按一下，
        // 直接落到「再来一轮 / 返回成长」上，就会刚看到成绩就重新出题或退出去
        suppressClickUntil = android.os.SystemClock.elapsedRealtime() + 1500L
        handler.postDelayed({
            if (!isFinishing && binding.resultPanel.visibility == View.VISIBLE) {
                binding.retryBtn.requestFocus()
            }
        }, 1600L)

        // 存一份答题记录
        val detail = JSONObject()
        detail.put("subject", subject)
        detail.put("grade", child.grade)
        val wrongArray = JSONArray()
        wrongList.forEach { (q, kp) ->
            wrongArray.put(JSONObject().put("q", q).put("kp", kp))
        }
        detail.put("wrong", wrongArray)
        QuizStore.saveRecord(child.petId, subject, child.grade, total, correctCount, detail.toString())
        // 每答完一轮，孩子农场里的植物 +1 健康、+1 成长值
        FarmStore.quizReward(child.petId)

        QuizAi.analyze(child.grade, subject, total, wrongList) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.weak.isNotEmpty()) QuizStore.saveAnalysis(child.petId, subject, result.weak)
                binding.resultAi.text = buildString {
                    if (result.weak.isNotEmpty()) {
                        append("这次欠缺的知识点：${result.weak.joinToString("、")}\n")
                    } else {
                        append("这次没有明显的欠缺知识点。\n")
                    }
                    if (result.advice.isNotBlank()) append("建议：${result.advice}")
                    if (result.note.isNotBlank()) append("\n（${result.note}）")
                }
            }
        }
    }

    /** 结果页刷出来后的一小段时间内忽略 OK，避免连按把页面重新出题或退回上一页 */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if ((keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == android.view.KeyEvent.KEYCODE_ENTER) &&
            android.os.SystemClock.elapsedRealtime() < suppressClickUntil
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val COUNT = 10
    }
}



