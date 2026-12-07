package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityMediaBinding
import com.aitv.launcher.databinding.ItemGrowthModuleBinding
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.iconFocus
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 媒体首页：视频 / 相册 / 音乐 / 扫码上传 */
class MediaActivity : BaseActivity() {

    private lateinit var binding: ActivityMediaBinding
    private var focusSettled = false

    private data class Module(
        val title: String,
        val desc: String,
        val icon: Int,
        val color: Int,
        val soft: Int,
        val onClick: () -> Unit
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMediaBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        // 顶部不带时间，也不要提示类信息
        binding.mediaClock.visibility = View.GONE
        binding.mediaSubtitle.visibility = View.GONE
        buildModules()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !focusSettled) {
            focusSettled = true
            // 等布局完成再聚焦，否则 requestFocus 静默失败、页面没有选中态
            binding.root.postDelayed({
                val target = (binding.rowTop.getChildAt(0) as? ViewGroup)?.getChildAt(0)
                val ok = target?.requestFocus() == true
                if (!ok) target?.post { target.requestFocus() }
            }, 150)
        }
    }

    private fun buildModules() {
        binding.rowTop.removeAllViews()
        binding.rowBottom.removeAllViews()

        val modules = listOf(
            Module(
                "视频",
                "电视里的影片、手机传进来的视频都能直接播，支持进度跳转和续播",
                R.drawable.ic_video,
                ContextCompat.getColor(this, R.color.growth_blue),
                ContextCompat.getColor(this, R.color.growth_blue_soft)
            ) { startActivity(Intent(this, VideoActivity::class.java)) },
            Module(
                "相册",
                "按拍摄日期排好的照片墙，按 OK 看大图，长按 OK 删除，也能选来当壁纸",
                R.drawable.ic_photo,
                ContextCompat.getColor(this, R.color.growth_amber),
                ContextCompat.getColor(this, R.color.growth_amber_soft)
            ) { startActivity(Intent(this, GalleryActivity::class.java)) },
            Module(
                "音乐",
                "扫描电视里的歌曲，支持歌词滚动、歌单和顺序循环；退出页面后照样接着放",
                R.drawable.ic_music,
                ContextCompat.getColor(this, R.color.growth_purple),
                ContextCompat.getColor(this, R.color.growth_purple_soft)
            ) { startActivity(Intent(this, MusicActivity::class.java)) },
            Module(
                "上传",
                "手机扫码进入上传页，照片和歌直接传进电视，传完相册音乐自动刷新",
                R.drawable.ic_upload,
                ContextCompat.getColor(this, R.color.growth_green),
                ContextCompat.getColor(this, R.color.growth_green_soft)
            ) { QrUploadDialog(this) {}.show() }
        )

        // 图标网格：每行个数跟随「每行应用数」，与成长页/应用页保持一致
        val cols = Prefs.columns
        binding.rowBottom.visibility = ViewGroup.GONE
        binding.rowTop.orientation = LinearLayout.VERTICAL
        modules.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                clipChildren = false
                clipToPadding = false
                layoutParams = if (isPhonePortrait) {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(118f)
                    ).apply { setMargins(0, dp(4f), 0, dp(4f)) }
                } else {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                    )
                }
            }
            // 不满一行时前后补空位，整行居中
            val pad = cols - chunk.size
            repeat(pad / 2) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            chunk.forEach { module ->
                val view = layoutInflater.inflate(R.layout.item_growth_module, row, false)
                view.layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                ).apply { setMargins(dp(6f), dp(4f), dp(6f), dp(4f)) }
                val card = ItemGrowthModuleBinding.bind(view)
                card.moduleTitle.text = module.title
                card.moduleIcon.setImageResource(module.icon)
                card.moduleIcon.setColorFilter(module.color)
                val oval = { c: Int ->
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                    }
                }
                card.iconWrap.background = oval(module.soft)
                // 应用页同款：整格不描框，只放大图标 + 底色加深，边框不会被裁
                view.iconFocus(card.iconWrap, scale = 1.2f) { on ->
                    val c = if (on) {
                        androidx.core.graphics.ColorUtils.blendARGB(module.soft, module.color, 0.30f)
                    } else module.soft
                    card.iconWrap.background = oval(c)
                }
                view.setOnClickListener { module.onClick() }
                row.addView(view)
            }
            repeat(pad - pad / 2) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            binding.rowTop.addView(row)
        }

        binding.rowTop.post {
            (binding.rowTop.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
    }
}
