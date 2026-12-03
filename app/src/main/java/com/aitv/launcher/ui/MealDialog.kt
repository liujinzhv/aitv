package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.SceneSlot
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale

/**
 * 吃饭时间的互动：早饭问睡觉起床刷牙，午饭问起床刷牙上学，晚饭问课堂和朋友。
 * 答案存 growth_chat，任务弹窗打开时会拿这些答案做预填，提交仍然只走任务弹窗。
 */
class MealDialog(
    private val host: Activity,
    private val pet: Pet,
    private val slot: SceneSlot,
    private val onDone: () -> Unit
) : Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    private val answers = LinkedHashMap<String, Boolean>()
    private val rows = mutableListOf<Pair<String, TextView>>()

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawable(ColorDrawable(0x00000000))
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val ctx = host
        val questions = slot.questions()
        val saved = GrowthStore.chat(pet.id, GrowthStore.todayKey(), slot)
        questions.forEach { q ->
            answers[q.key] = saved[q.key] ?: q.defaultYes
        }

        val root = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(30f), ctx.dp(24f), ctx.dp(30f), ctx.dp(22f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_panel)
        }
        root.addView(card, FrameLayout.LayoutParams(ctx.dp(760f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })

        card.addView(TextView(ctx).apply {
            text = "${slot.label}时间 · ${pet.name}"
            textSize = 27f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
        })
        card.addView(TextView(ctx).apply {
            text = "主人 ${pet.owner} 今天过得怎么样？用遥控器选“是 / 没有”，答完记到今天的任务里。"
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            setPadding(0, ctx.dp(6f), 0, ctx.dp(14f))
        })

        questions.forEach { q ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(18f), ctx.dp(12f), ctx.dp(18f), ctx.dp(12f))
                isFocusable = true
                isFocusableInTouchMode = true
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_primary)
                focusScale(1.01f, 6f)
            }
            val label = TextView(ctx).apply {
                text = q.text
                textSize = 18f
                setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            }
            val state = TextView(ctx).apply {
                text = ""
                textSize = 18f
                setTextColor(ContextCompat.getColor(ctx, R.color.growth_green))
                gravity = Gravity.END
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(state)
            row.setOnClickListener {
                answers[q.key] = !(answers[q.key] ?: false)
                render()
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = ctx.dp(8f)
            card.addView(row, lp)
            rows.add(q.key to state)
        }

        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, ctx.dp(12f), 0, 0)
        }
        val cancel = TextView(ctx).apply {
            text = "取消"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(ctx.dp(26f), ctx.dp(10f), ctx.dp(26f), ctx.dp(10f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_primary)
            focusScale(1.02f, 6f)
            setOnClickListener { dismiss() }
        }
        val ok = TextView(ctx).apply {
            text = "记下来"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(ctx.dp(30f), ctx.dp(10f), ctx.dp(30f), ctx.dp(10f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_primary)
            focusScale(1.02f, 6f)
            setOnClickListener {
                GrowthStore.saveChat(pet.id, GrowthStore.todayKey(), slot, answers)
                dismiss()
                onDone()
            }
        }
        footer.addView(cancel)
        footer.addView(ok, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = ctx.dp(14f) })
        card.addView(footer)

        setContentView(root)
        render()
        ok.post { ok.requestFocus() }
    }

    private fun render() {
        rows.forEach { (key, view) ->
            val yes = answers[key] ?: false
            view.text = if (yes) "是 ✓" else "没有 ✗"
            view.setTextColor(ContextCompat.getColor(host, if (yes) R.color.growth_green else R.color.growth_red))
        }
    }
}