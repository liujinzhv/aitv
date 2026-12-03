package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.PetView
import com.aitv.launcher.growth.Skins
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.toast

/** 今天的任务提交框：勾选完成项，提交后立即结算食物、健康和成长 */
class PetTaskDialog(
    private val host: Activity,
    private val petId: String,
    private val onSaved: () -> Unit
) : Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    private val date = GrowthStore.todayKey()
    private val pet = GrowthStore.pet(petId)
    private val record = GrowthStore.record(petId, date)
    // 今天吃饭时聊过的内容先预填进来，孩子提交时确认一下就行
    private val chat = GrowthStore.todayAnswers(petId)

    private var school = record?.school ?: chat["school"] ?: false
    private var homework = record?.homework ?: false
    private var sleep = record?.sleep ?: chat["sleep"] ?: false
    private var wake = record?.wake ?: chat["wake"] ?: false
    private var brush = record?.brush ?: chat["brush"] ?: false
    private var examGood = record?.examGood ?: false
    private var choreDone = record?.choreDone ?: false

    private val rows = LinkedHashMap<String, TextView>()
    private lateinit var footer: TextView
    private lateinit var foodHint: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = host
        val petData = pet ?: run {
            dismiss()
            return
        }

        val root = FrameLayout(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
            setBackgroundColor(0xD9120C08.toInt())
            isClickable = true
            // 遮罩只负责点击关闭，不能抢走遥控器焦点，否则上下键会停在空白遮罩上
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_dialog_cream)
            setPadding(ctx.dp(28f), ctx.dp(20f), ctx.dp(28f), ctx.dp(20f))
        }
        root.addView(
            panel,
            FrameLayout.LayoutParams(ctx.dp(720f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        )

        // 标题 + 宠物形象
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        panel.addView(head, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))

        val petView = PetView(ctx).apply {
            kind = petData.petKind
            skinIndex = petData.skinIndex
            sick = petData.sick
        }
        head.addView(petView, LinearLayout.LayoutParams(ctx.dp(84f), ctx.dp(84f)))

        val titleBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(14f), 0, 0, 0)
        }
        head.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleBox.addView(TextView(ctx).apply {
            text = "今天的任务 · ${petData.name}"
            textSize = 23f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
        })
        titleBox.addView(TextView(ctx).apply {
            text = "主人：${petData.owner} · ${date} · 提交后立即结算"
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            setPadding(0, ctx.dp(4f), 0, 0)
        })

        foodHint = TextView(ctx).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            setPadding(ctx.dp(12f), ctx.dp(7f), ctx.dp(12f), ctx.dp(7f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_bubble)
        }
        panel.addView(foodHint, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ctx.dp(12f)
        })

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH, ctx.dp(300f)).apply {
            topMargin = ctx.dp(8f)
        })

        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))

        addRow(list, "school", "按时上学", "当天有食物；没上学就没饭吃")
        addRow(list, "homework", "按时写作业", "完成 +10 成长值，宠物才能长大")
        addRow(list, "sleep", "按时睡觉", "完成 +2 健康度")
        addRow(list, "wake", "按时起床", "完成 +2 健康度")
        addRow(list, "brush", "按时刷牙", "完成 +2 健康度")
        addRow(list, "exam", "考试考得好", "解锁一套新皮肤")
        addRow(list, "chore", "帮爸妈做件事换粮食", petData.chore)

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, ctx.dp(8f), 0, 0)
        }
        panel.addView(actions, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))

        actions.addView(TextView(ctx).apply {
            text = "↑↓ 选择 · OK 勾选 / 取消"
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_faint))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val cancel = TextView(ctx).apply {
            text = "取消"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_pill_cream)
            isFocusable = true
            isClickable = true
            focusScale(1.03f, 4f)
            setOnClickListener { dismiss() }
        }
        actions.addView(cancel, LinearLayout.LayoutParams(ctx.dp(120f), ctx.dp(46f)).apply {
            marginEnd = ctx.dp(12f)
        })

        footer = TextView(ctx).apply {
            text = if (record != null) "更新提交" else "提交今天的答案"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_primary)
            isFocusable = true
            isClickable = true
            focusScale(1.04f, 6f)
            setOnClickListener { submit(petId) }
        }
        actions.addView(footer, LinearLayout.LayoutParams(ctx.dp(210f), ctx.dp(46f)))

        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
        }
        setCanceledOnTouchOutside(true)

        render()
        setOnShowListener {
            footer.postDelayed({ if (currentFocus == null) focusFirst() }, 120)
        }
        footer.post { focusFirst() }
    }

    private fun focusFirst() {
        (rows.values.firstOrNull() ?: footer).requestFocus()
    }

    /** 部分设备上 onCreate 里抢焦点会失败，窗口真正拿到焦点后补一次 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentFocus == null) focusFirst()
    }

    private fun addRow(list: LinearLayout, key: String, label: String, desc: String) {
        val ctx = host
        val row = TextView(ctx).apply {
            this.text = label
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14f), 0, ctx.dp(14f), 0)
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_list_item_cream)
            isFocusable = true
            isClickable = true
            focusScale(1.01f, 3f)
            setOnClickListener {
                toggle(key)
                render()
            }
        }
        list.addView(row, LinearLayout.LayoutParams(MATCH, ctx.dp(42f)))
        rows[key] = row

        // 描述挤在同一行会太窄，换行放在下方小字
        val hint = TextView(ctx).apply {
            this.text = desc
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_faint))
            setPadding(ctx.dp(40f), 0, ctx.dp(14f), ctx.dp(4f))
        }
        list.addView(hint, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun toggle(key: String) {
        when (key) {
            "school" -> school = !school
            "homework" -> homework = !homework
            "sleep" -> sleep = !sleep
            "wake" -> wake = !wake
            "brush" -> brush = !brush
            "exam" -> examGood = !examGood
            "chore" -> choreDone = !choreDone
        }
    }

    private fun render() {
        val ctx = host
        fun paint(key: String, label: String, checked: Boolean, note: String = "") {
            val row = rows[key] ?: return
            row.text = (if (checked) "✓  " else "○  ") + label + if (note.isNotEmpty()) "   $note" else ""
            row.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (checked) R.color.light_accent else R.color.light_text
                )
            )
        }
        paint("school", "按时上学", school)
        paint("homework", "按时写作业", homework)
        paint("sleep", "按时睡觉", sleep)
        paint("wake", "按时起床", wake)
        paint("brush", "按时刷牙", brush)
        paint("exam", "考试考得好", examGood)
        paint("chore", "帮爸妈做件事换粮食", choreDone)

        foodHint.text = when {
            school -> "今天按时上学，宠物有饭吃了。"
            choreDone -> "今天没上学，但已经帮爸妈做事换了买粮钱，宠物不会饿肚子。"
            else -> "今天没上学，也没有换粮：提交后宠物会饿肚子生病，需要补做「${pet?.chore ?: "家务"}」。"
        }
        footer.text = if (record != null) "更新提交" else "提交今天的答案"
    }

    private fun submit(petId: String) {
        val beforeSkins = pet?.unlockedSkins ?: 1
        val unlocked = GrowthStore.submit(
            petId = petId,
            date = date,
            school = school,
            homework = homework,
            sleep = sleep,
            wake = wake,
            brush = brush,
            examGood = examGood,
            choreDone = choreDone
        )
        if (unlocked != null) {
            GrowthStore.setSkin(petId, GrowthStore.pet(petId)?.unlockedSkins?.minus(1) ?: 0)
        }
        dismiss()
        onSaved()
        when {
            unlocked != null -> host.toast("考试真棒！解锁新皮肤：$unlocked")
            !school && !choreDone -> host.toast("今天没有食物，宠物饿肚子了，快帮爸妈做件事吧")
            beforeSkins < (pet?.unlockedSkins ?: beforeSkins) -> host.toast("宠物长大了")
            else -> host.toast("已提交今天的成长记录")
        }
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }
}