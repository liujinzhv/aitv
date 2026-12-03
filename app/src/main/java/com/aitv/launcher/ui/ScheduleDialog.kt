package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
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
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.PetSchedule
import com.aitv.launcher.growth.SceneSlot
import com.aitv.launcher.growth.SlotTime
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale

/**
 * 每只宠物的作息表：每段活动都能单独改开始 / 结束时间，按 15 分钟步进。
 * 改完点“保存”写进 growth_meta，场景按这张表决定现在演哪一段。
 */
class ScheduleDialog(
    private val host: Activity,
    private val pet: Pet,
    private val onSaved: () -> Unit
) : Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    private val schedule = PetSchedule.fromJson(
        com.aitv.launcher.growth.GrowthDb.readMeta("schedule_${pet.id}")
    )
    private val values = LinkedHashMap<String, Pair<Int, Int>>()

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawable(ColorDrawable(0x00000000))
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val ctx = host

        val root = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_dialog_cream)
            setPadding(ctx.dp(26f), ctx.dp(20f), ctx.dp(26f), ctx.dp(18f))
        }
        root.addView(panel, FrameLayout.LayoutParams(ctx.dp(860f), ctx.dp(760f)).apply {
            gravity = Gravity.CENTER
        })

        panel.addView(TextView(ctx).apply {
            text = "${pet.name} 的一天"
            textSize = 24f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
        })
        panel.addView(TextView(ctx).apply {
            text = "每段可以单独改，按 15 分钟走；改完点保存，场景立刻按新时间演。"
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            setPadding(0, ctx.dp(5f), 0, ctx.dp(10f))
        })

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        SceneSlot.values().forEach { slot ->
            val current = schedule.slots().first { it.slot == slot }
            values[slot.key] = current.start to current.end
            list.addView(buildRow(slot))
        }

        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, ctx.dp(10f), 0, 0)
        }
        val reset = TextView(ctx).apply {
            text = "全部恢复默认"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(ctx.dp(22f), ctx.dp(9f), ctx.dp(22f), ctx.dp(9f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_cream)
            focusScale(1.02f, 6f)
            setOnClickListener {
                SceneSlot.values().forEach { values[it.key] = it.start to it.end }
                rebuild(list)
            }
        }
        val save = TextView(ctx).apply {
            text = "保存"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(ctx.dp(30f), ctx.dp(9f), ctx.dp(30f), ctx.dp(9f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_primary)
            focusScale(1.02f, 6f)
            setOnClickListener {
                val fresh = PetSchedule()
                values.forEach { (key, range) ->
                    val slot = SceneSlot.of(key) ?: return@forEach
                    fresh.override(slot, range.first, range.second)
                }
                GrowthStore.saveSchedule(pet.id, fresh)
                dismiss()
                onSaved()
            }
        }
        footer.addView(reset)
        footer.addView(save, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = ctx.dp(12f) })
        panel.addView(footer)

        setContentView(root)
        save.post { save.requestFocus() }
    }

    private fun rebuild(list: LinearLayout) {
        list.removeAllViews()
        SceneSlot.values().forEach { list.addView(buildRow(it)) }
        list.getChildAt(0)?.requestFocus()
    }

    private fun buildRow(slot: SceneSlot): LinearLayout {
        val ctx = host
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14f), ctx.dp(8f), ctx.dp(14f), ctx.dp(8f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_bubble)
        }
        val name = TextView(ctx).apply {
            text = slot.label
            textSize = 16f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
        }
        row.addView(name, LinearLayout.LayoutParams(ctx.dp(150f), ViewGroup.LayoutParams.WRAP_CONTENT))

        val startValue = TextView(ctx).apply {
            textSize = 16f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            gravity = Gravity.CENTER
        }
        val endValue = TextView(ctx).apply {
            textSize = 16f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            gravity = Gravity.CENTER
        }
        fun render() {
            val v = values[slot.key] ?: (slot.start to slot.end)
            startValue.text = SlotTime.text(v.first)
            endValue.text = SlotTime.text(v.second)
        }
        render()

        fun stepButton(label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(ctx.dp(14f), ctx.dp(5f), ctx.dp(14f), ctx.dp(5f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_button_cream)
            focusScale(1.02f, 6f)
            setOnClickListener {
                onClick()
                render()
            }
        }

        fun shift(which: Int, delta: Int) {
            val v = values[slot.key] ?: return
            val start = if (which == 0) PetSchedule.clamp(v.first + delta) else v.first
            val end = if (which == 1) PetSchedule.clamp(v.second + delta) else v.second
            values[slot.key] = start to end
        }

        row.addView(stepButton("−") { shift(0, -15) })
        row.addView(startValue, LinearLayout.LayoutParams(ctx.dp(80f), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(stepButton("＋") { shift(0, 15) })
        row.addView(TextView(ctx).apply {
            text = "到"
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ctx.dp(40f), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(stepButton("−") { shift(1, -15) })
        row.addView(endValue, LinearLayout.LayoutParams(ctx.dp(80f), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(stepButton("＋") { shift(1, 15) })

        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = ctx.dp(6f)
        row.layoutParams = lp
        return row
    }
}