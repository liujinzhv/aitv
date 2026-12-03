package com.aitv.launcher.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aitv.launcher.Prefs
import com.aitv.launcher.media.ImageLoader
import com.aitv.launcher.media.MediaIndex
import com.aitv.launcher.model.PhotoItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主页空闲时自动播放的相册轮播页。
 * 切换动画轮流使用淡入、左右推入、上下推入、缓慢放大、翻页，模拟 PPT 的过渡效果。
 * 任意按键或触摸立即退出，回到主页。
 */
class IdleSlideshowActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var imageA: ImageView
    private lateinit var imageB: ImageView
    private lateinit var clock: TextView
    private lateinit var counter: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var photos: List<PhotoItem> = emptyList()
    private var index = 0
    private var tick = 0
    private var front: ImageView? = null
    private var started = false
    private var screenW = 1920
    private var screenH = 1080

    private val advance = Runnable { showNext() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars()
        screenW = resources.displayMetrics.widthPixels
        screenH = resources.displayMetrics.heightPixels
        buildUi()

        Thread {
            val list = runCatching {
                MediaIndex.photos().filter { File(it.path).exists() }
            }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                photos = list
                if (photos.isEmpty()) {
                    finish()
                    return@runOnUiThread
                }
                started = true
                imageA.setImageBitmap(null)
                imageB.setImageBitmap(null)
                front = imageA
                loadInto(imageA, photos[0])
                imageA.animate().alpha(1f).setDuration(700).start()
                updateClock()
                updateCounter()
                handler.postDelayed(advance, Prefs.idleSlideSeconds * 1000L)
            }
        }.start()
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        imageA = newImage()
        imageB = newImage()
        root.addView(imageA)
        root.addView(imageB)

        // 右上角时钟，像屏保一样提示"现在几点"
        clock = TextView(this).apply {
            setTextColor(Color.argb(210, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setShadowLayer(8f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
        root.addView(
            clock,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = 36
                rightMargin = 56
            }
        )

        // 左下角提示 + 张数，10 秒后自动淡出
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        counter = TextView(this).apply {
            setTextColor(Color.argb(190, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setShadowLayer(6f, 0f, 2f, Color.argb(150, 0, 0, 0))
        }
        val hint = TextView(this).apply {
            text = "按任意键返回主页"
            setTextColor(Color.argb(140, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setShadowLayer(6f, 0f, 2f, Color.argb(150, 0, 0, 0))
        }
        bottom.addView(counter)
        bottom.addView(hint)
        root.addView(
            bottom,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                leftMargin = 56
                bottomMargin = 40
            }
        )
        bottom.alpha = 1f
        bottom.postDelayed({ bottom.animate().alpha(0f).setDuration(1200).start() }, 10_000L)

        setContentView(root)
    }

    private fun newImage(): ImageView = ImageView(this).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        alpha = 0f
    }

    private fun loadInto(view: ImageView, photo: PhotoItem) {
        ImageLoader.loadFile(view, photo.path, screenW, screenH)
    }

    private fun showNext() {
        if (!started || isFinishing || isDestroyed) return
        if (Prefs.lockEnabled) { finish(); return }
        index = (index + 1) % photos.size
        val next = if (front === imageA) imageB else imageA
        val prev = front ?: imageA
        loadInto(next, photos[index])
        updateCounter()
        val duration = Prefs.idleSlideSeconds * 1000L
        when (tick % 5) {
            0 -> fade(prev, next)
            1 -> push(prev, next, horizontal = true)
            2 -> push(prev, next, horizontal = false)
            3 -> zoom(prev, next)
            else -> flip(prev, next)
        }
        front = next
        tick++
        handler.postDelayed(advance, duration)
    }

    /** 复位两张图的变换，保证上一轮动画不会残留 */
    private fun reset(view: ImageView) {
        view.animate().cancel()
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotationX = 0f
        view.rotationY = 0f
        view.alpha = 0f
        view.visibility = View.VISIBLE
    }

    private fun fade(prev: ImageView, next: ImageView) {
        reset(next)
        next.alpha = 0f
        next.scaleX = 1.04f
        next.scaleY = 1.04f
        next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(900).start()
        prev.animate().alpha(0f).setDuration(900).start()
    }

    private fun push(prev: ImageView, next: ImageView, horizontal: Boolean) {
        reset(next)
        next.alpha = 1f
        if (horizontal) {
            next.translationX = screenW.toFloat()
            prev.animate().translationX(-screenW * 0.32f).alpha(0.65f).setDuration(700).start()
            next.animate().translationX(0f).setDuration(700).start()
        } else {
            next.translationY = screenH.toFloat()
            prev.animate().translationY(-screenH * 0.28f).alpha(0.65f).setDuration(700).start()
            next.animate().translationY(0f).setDuration(700).start()
        }
    }

    private fun zoom(prev: ImageView, next: ImageView) {
        reset(next)
        next.alpha = 0f
        next.scaleX = 0.98f
        next.scaleY = 0.98f
        next.animate().alpha(1f).scaleX(1.06f).scaleY(1.06f).setDuration(1600).start()
        prev.animate().alpha(0f).scaleX(1.12f).scaleY(1.12f).setDuration(1600).start()
    }

    private fun flip(prev: ImageView, next: ImageView) {
        val distance = 4000f * resources.displayMetrics.density
        prev.cameraDistance = distance
        next.cameraDistance = distance
        reset(next)
        next.alpha = 0f
        next.rotationY = -90f
        prev.animate().rotationY(90f).alpha(0f).setDuration(600).start()
        next.animate().rotationY(0f).alpha(1f).setDuration(600).start()
    }

    private fun updateClock() {
        clock.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
        handler.postDelayed({ if (!isFinishing) updateClock() }, 20_000L)
    }

    private fun updateCounter() {
        if (photos.isEmpty()) return
        counter.text = "${index + 1} / ${photos.size}"
    }

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            // 音量键仍交给系统，其余按键一律退出
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                return super.dispatchKeyEvent(event)
            }
            finish()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            finish()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
