package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale

/**
 * 家长密码验证框：用于进入 MyTV 设置前校验 Prefs.lockPin。
 * 遥控器可用：数字键盘可聚焦，四位输入后自动校验。
 */
class PinGateDialog(
    private val host: Activity,
    private val onSuccess: () -> Unit,
    private val onCancel: () -> Unit,
    private val titleText: String = "家长验证",
    private val subtitleText: String = "请输入 4 位家长密码，验证后才能修改设置",
    private val cancelText: String = "取消，返回桌面"
) : Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    private var code = ""
    private val dots = mutableListOf<TextView>()
    private lateinit var errorView: TextView
    private var checking = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = host
        val root = FrameLayout(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusable = true
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ctx.dp(28f), ctx.dp(24f), ctx.dp(28f), ctx.dp(24f))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_panel)
        }
        // 手机竖屏宽度只有 400dp 左右，卡片按屏幕宽度收窄，避免右侧被裁掉
        val screenWidth = ctx.resources.displayMetrics.widthPixels
        val cardWidth = minOf(ctx.dp(560f), screenWidth - ctx.dp(28f))
        val cardParams = FrameLayout.LayoutParams(
            cardWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER }
        root.addView(card, cardParams)

        card.addView(TextView(ctx).apply {
            text = titleText
            textSize = 26f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
            gravity = Gravity.CENTER
        })
        card.addView(TextView(ctx).apply {
            text = subtitleText
            textSize = 15f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            gravity = Gravity.CENTER
            setPadding(0, ctx.dp(8f), 0, 0)
        })

        val dotRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, ctx.dp(22f), 0, ctx.dp(6f))
        }
        repeat(4) {
            val dot = TextView(ctx).apply {
                gravity = Gravity.CENTER
                textSize = 24f
                setTextColor(ContextCompat.getColor(ctx, R.color.light_text))
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_pin_input_cream)
                isFocusable = false
            }
            val lp = LinearLayout.LayoutParams(ctx.dp(56f), ctx.dp(60f))
            lp.setMargins(ctx.dp(8f), 0, ctx.dp(8f), 0)
            dotRow.addView(dot, lp)
            dots.add(dot)
        }
        card.addView(dotRow)

        errorView = TextView(ctx).apply {
            text = ""
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_error))
            gravity = Gravity.CENTER
            minHeight = ctx.dp(22f)
        }
        card.addView(errorView)

        val pad = GridLayout(ctx).apply {
            columnCount = 3
            rowCount = 4
            setPadding(0, ctx.dp(10f), 0, 0)
        }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "清空", "0", "删除")
        var firstKey: TextView? = null
        keys.forEachIndexed { index, label ->
            val key = TextView(ctx).apply {
                text = label
                textSize = if (label.length > 1) 17f else 23f
                setTextColor(ContextCompat.getColor(ctx, if (label == "清空" || label == "删除") R.color.light_text_dim else R.color.light_text))
                gravity = Gravity.CENTER
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_pin_key_cream)
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                focusScale(1.04f, 4f)
                setOnClickListener { onKey(label) }
            }
            if (firstKey == null) firstKey = key
            val row = index / 3
            val col = index % 3
            val params = GridLayout.LayoutParams(
                GridLayout.spec(row, 1, 1f),
                GridLayout.spec(col, 1, 1f)
            ).apply {
                width = 0
                height = ctx.dp(56f)
                setMargins(ctx.dp(5f), ctx.dp(5f), ctx.dp(5f), ctx.dp(5f))
            }
            pad.addView(key, params)
        }
        card.addView(
            pad,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val cancel = TextView(ctx).apply {
            text = cancelText
            textSize = 18f
            setTextColor(ContextCompat.getColor(ctx, R.color.light_text_dim))
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_pin_key_cream)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            focusScale(1.03f, 4f)
            setOnClickListener {
                dismiss()
                onCancel()
            }
        }
        card.addView(cancel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(52f)
        ).apply { topMargin = ctx.dp(14f) })

        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.42f)
            val cream = ContextCompat.getColor(ctx, R.color.cream_bg)
            navigationBarColor = cream
            statusBarColor = cream
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                isNavigationBarContrastEnforced = false
            }
        }
        root.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            )
        setCanceledOnTouchOutside(false)
        setOnCancelListener {
            onCancel()
        }
        firstKey?.post { firstKey?.requestFocus() }
    }

    private fun onKey(label: String) {
        if (checking) return
        when (label) {
            "清空" -> {
                code = ""
                render()
            }
            "删除" -> {
                code = code.dropLast(1)
                render()
            }
            else -> {
                if (code.length >= 4) return
                code += label
                render()
                if (code.length == 4) verify()
            }
        }
    }

    private fun render() {
        errorView.text = ""
        dots.forEachIndexed { index, dot ->
            dot.text = if (index < code.length) code[index].toString() else ""
        }
    }

    private fun verify() {
        checking = true
        if (code == Prefs.lockPin) {
            dismiss()
            onSuccess()
            return
        }
        errorView.text = "密码不对，请重试"
        code = ""
        checking = false
        render()
        errorView.text = "密码不对，请重试"
    }
}
