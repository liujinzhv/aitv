package com.aitv.launcher.util

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.util.Locale
import kotlin.math.abs

fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

/** 焦点被选中：放大 + 抬起 + 描边，统一走 SelectionFx */
fun View.focusScale(scale: Float = 1.05f, elevationDp: Float = 10f) {
    SelectionFx.applyFocus(this, scale, elevationDp)
}

/** 应用页同款：整格不描框，只把图标放大，选中框不会被行高裁掉 */
fun View.iconFocus(vararg icons: View, scale: Float = 1.14f, onFocus: ((Boolean) -> Unit)? = null) {
    SelectionFx.iconFocus(this, *icons, scale = scale, onFocus = onFocus)
}

/** 透明玻璃卡片背景，透出桌面壁纸，带焦点描边（描边画最上层，避免被渐变色盖住） */
fun featureCardBackground(
    context: Context,
    color1: Int,
    color2: Int,
    lightBackground: Boolean = false
): Drawable {
    val radius = context.dp(18f).toFloat()

    fun fill(color: Int): Drawable = GradientDrawable().apply {
        cornerRadius = radius
        setColor(color)
    }

    fun tint(a: Int, b: Int): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(alpha(color1, a), alpha(color2, b))
    ).apply { cornerRadius = radius }

    fun border(widthDp: Float, color: Int): Drawable = GradientDrawable().apply {
        cornerRadius = radius
        setColor(Color.TRANSPARENT)
        setStroke(context.dp(widthDp), color)
    }

    fun normal(): Drawable = LayerDrawable(
        arrayOf(
            fill(0x26070B11),
            tint(0x70, 0x30),
            border(1f, if (lightBackground) 0x3311151B else 0x2BFFFFFF)
        )
    )

    fun focused(): Drawable = LayerDrawable(
        arrayOf(
            fill(if (lightBackground) 0x22000000 else 0x440B1119),
            tint(0xC8, 0x66),
            border(
                if (lightBackground) 1.5f else 1f,
                if (lightBackground) 0xCC11151B.toInt() else 0x73FFFFFF
            )
        )
    )

    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused())
        addState(intArrayOf(android.R.attr.state_pressed), focused())
        addState(intArrayOf(), normal())
    }
}

private fun alpha(color: Int, value: Int): Int = Color.argb(
    value.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color)
)

fun Activity.toast(msg: String) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

fun Activity.immersive() {
    // 手机竖屏：状态栏显示且透明（背后就是页面自身内容/壁纸）；电视横屏继续全屏沉浸
    if (isPhonePortraitScreen()) {
        transparentStatusBar(lightIcons = false)
        return
    }
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        )
}

/** 手机竖屏：状态栏透明、内容延伸到状态栏下面，再用顶部内边距把内容推回来 */
private fun Activity.transparentStatusBar(lightIcons: Boolean) {
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    window.statusBarColor = Color.TRANSPARENT
    var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    if (lightIcons) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = flags
    applyStatusBarInset()
}

/** 顶部让出状态栏高度，避免内容被状态栏压住 */
private fun Activity.applyStatusBarInset() {
    val id = resources.getIdentifier("status_bar_height", "dimen", "android")
    val height = if (id > 0) resources.getDimensionPixelSize(id) else 0
    findViewById<View>(android.R.id.content)?.setPadding(0, height, 0, 0)
}

/** 手机竖屏：显示状态栏用 */
private fun Activity.isPhonePortraitScreen(): Boolean =
    resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT

fun Activity.keepScreenOn() {
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}

/** 浅色页面：导航栏透明并让奶白页面延伸到屏幕底部，避免底部出现黑条 */
fun Activity.lightPageChrome() {
    val cream = androidx.core.content.ContextCompat.getColor(this, com.aitv.launcher.R.color.cream_bg)
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        window.isNavigationBarContrastEnforced = false
    }
    window.navigationBarColor = cream
    // 手机竖屏状态栏透明（与奶白页面无缝），电视端保持奶白
    if (isPhonePortraitScreen()) {
        transparentStatusBar(lightIcons = true)
        // 导航栏保留奶白底 + 深色图标
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            )
        return
    }
    window.statusBarColor = cream
    window.decorView.setBackgroundColor(cream)
    // 不隐藏导航栏：隐藏后系统会留一条黑色手势区，浅色页面看起来像断层。
    // 保留布局延伸 + 浅色图标，让导航栏本身也显示奶白底。
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        )
}

fun formatDuration(ms: Long): String {
    if (ms <= 0 || ms == Long.MIN_VALUE) return "--:--"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1 -> String.format(Locale.US, "%.1f GB", gb)
        mb >= 1 -> String.format(Locale.US, "%.0f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

/** 由标题生成稳定的暗色，用作没有海报时的占位底色 */
fun colorFromKey(key: String): Int {
    val hash = abs(key.hashCode())
    val hue = (hash % 360).toFloat()
    return Color.HSVToColor(floatArrayOf(hue, 0.38f, 0.34f))
}

fun CharSequence.isNotBlankStr(): Boolean = this.toString().isNotBlank()

