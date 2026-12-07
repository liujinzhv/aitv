package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale

/**
 * 学习范围选择框：预习复习、单词消消乐进来先弹这个，选完再开始。
 *
 * 学段 → 科目（可选）→ 年级，最后点「开始」。遥控器可聚焦。
 */
class StudyScopeDialog(
    private val host: Activity,
    private val title: String,
    private val stages: List<String>,
    private val subjectsOf: ((String) -> List<String>)?,
    private val gradesOf: (String) -> List<String>,
    initialStage: String,
    initialSubject: String? = null,
    initialGrade: String? = null,
    private val showAllGrade: Boolean = true,
    private val onConfirm: (stage: String, subject: String?, grade: String?) -> Unit,
    private val onCancel: () -> Unit
) : Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    private var stage: String = initialStage
    private var subject: String? = initialSubject
    private var grade: String? = initialGrade

    private val stageChips = LinkedHashMap<String, TextView>()
    private val subjectChips = LinkedHashMap<String, TextView>()
    private val gradeChips = LinkedHashMap<String?, TextView>()

    private lateinit var subjectSection: LinearLayout
    private lateinit var gradeSection: LinearLayout
    private lateinit var startBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = host
        val root = android.widget.FrameLayout(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(26f), ctx.dp(22f), ctx.dp(26f), ctx.dp(20f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_panel)
        }
        val screenWidth = ctx.resources.displayMetrics.widthPixels
        val cardWidth = minOf(ctx.dp(720f), screenWidth - ctx.dp(36f))
        root.addView(card, android.widget.FrameLayout.LayoutParams(
            cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })

        card.addView(TextView(ctx).apply {
            text = title
            textSize = 24f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(ctx).apply {
            text = "先选好学段、科目和年级，点「开始」进入"
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            setPadding(0, ctx.dp(6f), 0, 0)
        })

        card.addView(sectionTitle("学段"))
        card.addView(scrollRow().also { scroll ->
            val row = scroll.getChildAt(0) as LinearLayout
            stages.forEach { s ->
                val chip = chip(s) {
                    if (stage != s) {
                        stage = s
                        if (subjectsOf != null) {
                            subject = subjectsOf.invoke(s).firstOrNull()
                            rebuildSubjectRow()
                        }
                        rebuildGradeRow()
                        paint()
                    }
                }
                stageChips[s] = chip
                row.addView(chip, chipParams(42f))
            }
        })

        subjectSection = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card.addView(subjectSection)
        if (subjectsOf != null) {
            subjectSection.addView(sectionTitle("科目"))
            subjectSection.addView(scrollRow().also { scroll ->
                (scroll.getChildAt(0) as LinearLayout).id = View.generateViewId()
                subjectRowHost = scroll.getChildAt(0) as LinearLayout
            })
            rebuildSubjectRow()
        }

        gradeSection = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card.addView(gradeSection)
        gradeSection.addView(sectionTitle("年级"))
        gradeSection.addView(scrollRow().also { scroll ->
            gradeRowHost = scroll.getChildAt(0) as LinearLayout
        })
        rebuildGradeRow()

        // 底部按钮
        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, ctx.dp(14f), 0, 0)
        }
        val cancel = actionBtn("取消", primary = false) {
            dismiss()
            onCancel()
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dp(50f)
        ).apply { rightMargin = ctx.dp(12f) })
        startBtn = actionBtn("开始", primary = true) {
            if (subjectsOf != null && subject.isNullOrBlank()) {
                subject = subjectsOf.invoke(stage).firstOrNull()
            }
            dismiss()
            onConfirm(stage, if (subjectsOf != null) subject else null, grade)
        }
        buttons.addView(startBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dp(50f)
        ))
        card.addView(buttons)

        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.42f)
        }
        setOnCancelListener { onCancel() }
        paint()
        startBtn.post { startBtn.requestFocus() }
    }

    private var subjectRowHost: LinearLayout? = null
    private var gradeRowHost: LinearLayout? = null

    private fun sectionTitle(text: String): TextView = TextView(host).apply {
        this.text = text
        textSize = 13f
        setTextColor(ContextCompat.getColor(host, R.color.light_text_faint))
        setPadding(0, host.dp(14f), 0, host.dp(4f))
    }

    private fun scrollRow(): HorizontalScrollView = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        addView(LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(host).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 15f
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setPadding(host.dp(18f), 0, host.dp(18f), 0)
        focusScale(1.06f, 4f)
        setOnFocusChangeListener { _, _ -> paint() }
        setOnClickListener {
            android.util.Log.i("ScopeDialog", "chip click: $label")
            onClick()
        }
    }

    private fun chipParams(heightDp: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(heightDp))
            .apply { rightMargin = host.dp(10f) }

    private fun actionBtn(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(host).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 16f
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setPadding(host.dp(28f), 0, host.dp(28f), 0)
        focusScale(1.05f, 4f)
        setBackgroundResource(R.drawable.bg_pill_cream)
        setTextColor(ContextCompat.getColor(host, if (primary) R.color.light_accent else R.color.light_text))
        if (primary) typeface = Typeface.DEFAULT_BOLD
        setOnFocusChangeListener { _, _ -> paint() }
        setOnClickListener {
            android.util.Log.i("ScopeDialog", "btn click: $label")
            onClick()
        }
    }

    private fun rebuildSubjectRow() {
        val subjects = subjectsOf?.invoke(stage).orEmpty()
        if (subject !in subjects) subject = subjects.firstOrNull()
        val row = subjectRowHost ?: return
        row.removeAllViews()
        subjectChips.clear()
        subjects.forEach { name ->
            val c = chip(name) {
                if (subject != name) {
                    subject = name
                    // 非英语科目没有分年级的单词，年级选择没意义，但仍保留可点
                    paint()
                }
            }
            subjectChips[name] = c
            row.addView(c, chipParams(40f))
        }
    }

    private fun rebuildGradeRow() {
        val row = gradeRowHost ?: return
        row.removeAllViews()
        gradeChips.clear()
        val options = ArrayList<Pair<String?, String>>()
        if (showAllGrade) options.add(null to "全部")
        gradesOf(stage).forEach { options.add(it to it) }
        if (options.none { it.first == grade }) {
            grade = options.firstOrNull()?.first
        }
        options.forEach { (value, label) ->
            val c = chip(label) {
                if (grade != value) {
                    grade = value
                    paint()
                }
            }
            gradeChips[value] = c
            row.addView(c, chipParams(38f))
        }
        subjectSection.visibility = if (subjectsOf != null) View.VISIBLE else View.GONE
    }

    private fun paint() {
        val accent = ContextCompat.getColor(host, R.color.light_accent)
        val accentSoft = ContextCompat.getColor(host, R.color.light_selected_fill)
        val dim = ContextCompat.getColor(host, R.color.light_text_dim)
        val text = ContextCompat.getColor(host, R.color.light_text)
        val stroke = ContextCompat.getColor(host, R.color.cream_stroke)
        val panel = ContextCompat.getColor(host, R.color.cream_panel)

        fun paintChip(c: TextView, on: Boolean) {
            c.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.background = GradientDrawable().apply {
                cornerRadius = host.dp(21f).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(host.dp(2f), accent)
                    }
                    c.hasFocus() -> {
                        setColor(panel)
                        setStroke(host.dp(2f), dim)
                    }
                    else -> {
                        setColor(panel)
                        setStroke(host.dp(1f), stroke)
                    }
                }
            }
            c.setTextColor(if (on) accent else if (c.hasFocus()) text else dim)
        }

        stageChips.forEach { (s, c) -> paintChip(c, s == stage) }
        subjectChips.forEach { (s, c) -> paintChip(c, s == subject) }
        gradeChips.forEach { (g, c) -> paintChip(c, g == grade) }
    }
}
