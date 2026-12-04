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
import com.aitv.launcher.App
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
class IdleSlideshowActivity : BaseActivity() {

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
    private var transitioning = false
    private var screenW = 1920
    private var screenH = 1080

    private val advance = Runnable { showNext() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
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
                reveal(imageA, 0)
                updateClock()
                updateCounter()
                handler.removeCallbacks(watch)
                handler.postDelayed(watch, 1500L)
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

    /**
     * 强制走一遍完整加载：先 cancel 掉旧 tag，再 loadFile。
     * 否则同一张图重复装进同一个 ImageView 时，ImageLoader.prepare 会命中"同 key 早退"分支直接返回，
     * 画面就空着——电视上看到的就是按时长轮流出现的一整屏黑。
     */
    private fun loadInto(view: ImageView, photo: PhotoItem) {
        ImageLoader.cancel(view)
        ImageLoader.loadFile(view, photo.path, screenW, screenH)
    }

    private fun showNext() {
        if (!started || isFinishing || isDestroyed) return
        if (Prefs.lockEnabled) { finish(); return }
        index = (index + 1) % photos.size
        val next = if (front === imageA) imageB else imageA
        val prev = front ?: imageA
        if (prev === next) {
            // 正常不会发生；真发生了宁可原地不动，也不能去清空正在显示的那张
            App.logWarn("相册轮播：前后是同一个图层，跳过本次切换")
            handler.postDelayed(advance, Prefs.idleSlideSeconds * 1000L)
            return
        }
        App.log("相册轮播 ${index + 1}/${photos.size} ${photos[index].name}")
        loadInto(next, photos[index])
        updateCounter()
        // 等新图真正解码完成再过渡：解码慢时上一张继续整屏显示，不会出现半张黑片、也不会两张叠着
        awaitBitmap(prev, next, 0)
    }

    /** 首图也等解码完成再亮相，避免先露黑底再"蹦"出照片 */
    private fun reveal(view: ImageView, attempt: Int) {
        if (isFinishing || isDestroyed) return
        if (view.drawable == null && attempt < 12) {
            handler.postDelayed({ reveal(view, attempt + 1) }, 120L)
            return
        }
        view.animate().alpha(1f).setDuration(700).start()
    }

    private fun awaitBitmap(prev: ImageView, next: ImageView, attempt: Int) {
        if (!started || isFinishing || isDestroyed) return
        if (next.drawable == null) {
            if (attempt < 12) {
                handler.postDelayed({ awaitBitmap(prev, next, attempt + 1) }, 120L)
                return
            }
            // 这张图在这台电视上解不出来：宁可多留上一张，也绝不切到黑屏
            App.logWarn("相册轮播：解码超时，跳过 ${photos[index].path}")
            handler.postDelayed(advance, Prefs.idleSlideSeconds * 1000L)
            return
        }
        startTransition(prev, next)
        val duration = Prefs.idleSlideSeconds * 1000L
        handler.postDelayed(advance, duration)
    }

    private fun startTransition(prev: ImageView, next: ImageView) {
        transitioning = true
        when (tick % 5) {
            0 -> fade(prev, next)
            1 -> push(prev, next, horizontal = true)
            2 -> push(prev, next, horizontal = false)
            3 -> zoom(prev, next)
            else -> flip(prev, next)
        }
        front = next
        tick++
        handler.postDelayed({ transitioning = false }, 1100L)
    }

    /**
     * 看门狗：停留期间只要发现当前这张被藏起来、透明度没到 1，或者干脆丢了图，立刻纠正回来。
     * 电视长时间轮播最怕"某一次过渡没走完就黑着"，这里兜住这种情况。
     */
    private val watch = object : Runnable {
        override fun run() {
            if (!started || isFinishing || isDestroyed) return
            val f = front
            if (f != null) {
                if (f.visibility != View.VISIBLE) f.visibility = View.VISIBLE
                if (f.drawable == null) {
                    App.logWarn("相册轮播：当前照片丢失，重新加载 ${photos[index].path}")
                    loadInto(f, photos[index])
                } else if (!transitioning && f.alpha < 0.999f) {
                    f.animate().cancel()
                    f.alpha = 1f
                }
            }
            handler.postDelayed(this, 1500L)
        }
    }

    /** 复位两张图的变换，保证上一轮动画不会残留；alpha 归零后先不露脸 */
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

    /**
     * 上一张收场：动画跑完立刻把它彻底移出绘制。
     * 之前 push 转场只把上一张推到 -32% 宽、alpha 降到 0.65 就不管了，
     * 结果旧照片一直半透明地压在新照片上，电视上看起来就是"两张图同时出现"。
     */
    private fun retire(prev: ImageView) {
        prev.alpha = 0f
        prev.translationX = 0f
        prev.translationY = 0f
        prev.scaleX = 1f
        prev.scaleY = 1f
        prev.rotationX = 0f
        prev.rotationY = 0f
        prev.visibility = View.INVISIBLE
    }

    /**
     * 五种过渡都按"上一张先走干净、下一张再登场"的顺序执行。
     * 之前是两张同时做动画（淡入淡出、推入并排），加上 push 结束后旧图残留半透明，
     * 电视上就经常看到两张照片叠在一起。顺序执行后任何时刻屏幕上只有一张。
     */
    private fun fade(prev: ImageView, next: ImageView) {
        reset(next)
        next.scaleX = 1.06f
        next.scaleY = 1.06f
        // 上一张淡出很快（120ms），下一张一露面就从 0.35 起步，避免中间出现纯黑帧
        prev.animate().alpha(0f).setDuration(120).withEndAction {
            retire(prev)
            next.alpha = 0.35f
            next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340).start()
        }.start()
    }

    private fun push(prev: ImageView, next: ImageView, horizontal: Boolean) {
        reset(next)
        next.alpha = 1f
        if (horizontal) {
            // 上一张滑出去和下一张滑进来首尾相接（不是重叠），中间不留黑场
            next.translationX = screenW.toFloat()
            next.animate().translationX(0f).setDuration(360).start()
            prev.animate().translationX(-screenW.toFloat()).setDuration(360).withEndAction {
                retire(prev)
            }.start()
        } else {
            next.translationY = screenH.toFloat()
            next.animate().translationY(0f).setDuration(360).start()
            prev.animate().translationY(-screenH.toFloat()).setDuration(360).withEndAction {
                retire(prev)
            }.start()
        }
    }

    private fun zoom(prev: ImageView, next: ImageView) {
        reset(next)
        next.scaleX = 0.98f
        next.scaleY = 0.98f
        prev.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(160).withEndAction {
            retire(prev)
            next.alpha = 0.4f
            next.animate().alpha(1f).scaleX(1.02f).scaleY(1.02f).setDuration(600).start()
        }.start()
    }

    private fun flip(prev: ImageView, next: ImageView) {
        val distance = 4000f * resources.displayMetrics.density
        prev.cameraDistance = distance
        next.cameraDistance = distance
        reset(next)
        next.rotationY = -90f
        next.alpha = 0.3f
        prev.animate().rotationY(90f).alpha(0f).setDuration(140).withEndAction {
            retire(prev)
            next.animate().rotationY(0f).alpha(1f).setDuration(360).start()
        }.start()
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
