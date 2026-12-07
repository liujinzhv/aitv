package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityGrowthBinding
import com.aitv.launcher.databinding.ItemGrowthModuleBinding
import com.aitv.launcher.growth.FarmStore
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.iconFocus
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 成长首页：萌宠家园 / 开心农场 / 成长故事 / 家长设置 */
class GrowthActivity : BaseActivity() {

    private lateinit var binding: ActivityGrowthBinding
    private val portraitScroll: ScrollView by lazy { findViewById(R.id.growthScroll) }
    private val portraitList: LinearLayout by lazy { findViewById(R.id.growthPortraitList) }
    private var focusSettled = false
    private var laidOutColumns = -1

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
        binding = ActivityGrowthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        val date = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
        binding.growthDate.text = date
        binding.growthDate.visibility = ViewGroup.GONE
        // 不要提示信息：顶部的小字提醒直接隐藏
        binding.growthSubtitle.visibility = ViewGroup.GONE
        buildModules()
    }

    override fun onResume() {
        super.onResume()
        focusSettled = false
        // 每次进成长页，把农场欠着的日子按 19 点规则补结算
        runCatching { FarmStore.settleAll() }
        // 设置里改了「每行应用数」后回来，网格要重排
        if (!isPhonePortrait && laidOutColumns != Prefs.columns) buildModules()
        val pets = GrowthStore.pets()
        binding.growthSubtitle.text = if (pets.isEmpty()) {
            "还没有宠物，先去家长设置里领养一只吧"
        } else {
            "本学期 ${GrowthStore.semesterStart()} 开始 · 家里有 ${pets.size} 只小宠物"
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !focusSettled) {
            focusSettled = true
            // 等布局完成再聚焦，否则 requestFocus 会静默失败、页面没有任何选中态
            binding.root.postDelayed({
                val target = if (isPhonePortrait) {
                    (portraitList.getChildAt(0) as? ViewGroup)?.getChildAt(0)
                } else {
                    (binding.rowTop.getChildAt(0) as? ViewGroup)?.getChildAt(0)
                }
                val ok = target?.requestFocus() == true
                if (!ok) target?.post { target.requestFocus() }
            }, 150)
        }
    }

    private fun buildModules() {
        laidOutColumns = Prefs.columns
        binding.rowTop.removeAllViews()
        binding.rowBottom.removeAllViews()

        val modules = listOf(
            Module(
                "萌宠家园",
                "按时上学才有饭吃，按时写作业才会长大；考试考得好还能解锁新皮肤",
                R.drawable.ic_paw,
                ContextCompat.getColor(this, R.color.growth_green),
                ContextCompat.getColor(this, R.color.growth_green_soft)
            ) { startActivity(Intent(this, PetHomeActivity::class.java)) },
            Module(
                "开心农场",
                "种胡萝卜或大白菜，答题帮它长大，满 100 就能收获；每天 19 点后结算健康",
                R.drawable.ic_farm,
                ContextCompat.getColor(this, R.color.growth_amber),
                ContextCompat.getColor(this, R.color.growth_amber_soft)
            ) { startActivity(Intent(this, FarmActivity::class.java)) },
            Module(
                "单词消消乐",
                "小学到大学四段词库，按年级选；配错的词记进错词本，大模型照错词出题",
                R.drawable.ic_word,
                ContextCompat.getColor(this, R.color.growth_teal),
                ContextCompat.getColor(this, R.color.growth_teal_soft)
            ) { startActivity(Intent(this, WordMatchActivity::class.java)) },
            Module(
                "知识挑战",
                "按孩子的年级和薄弱知识点出 10 道题，答完帮他找出没掌握的地方",
                R.drawable.ic_quiz,
                ContextCompat.getColor(this, R.color.growth_red),
                ContextCompat.getColor(this, R.color.growth_red_soft)
            ) { startActivity(Intent(this, QuizActivity::class.java)) },
            Module(
                "预习复习",
                "英语按教材顺序过单词，可下载例句边看边听；语文、数学等科目直接打开官方正版电子课本",
                R.drawable.ic_study,
                ContextCompat.getColor(this, R.color.growth_blue),
                ContextCompat.getColor(this, R.color.growth_blue_soft)
            ) { startActivity(Intent(this, WordStudyActivity::class.java)) },
            Module(
                "作业助手",
                "拍作业照片，自动拼成一张交给大模型：只找没写的和写错的，记进错题本，不给答案",
                R.drawable.ic_study,
                ContextCompat.getColor(this, R.color.growth_red),
                ContextCompat.getColor(this, R.color.growth_red_soft)
            ) { startActivity(Intent(this, HomeworkActivity::class.java)) },
            Module(
                "成长故事",
                "把这一学期按周串起来：谁按时上学、谁按时写作业，一眼就能看到",
                R.drawable.ic_story,
                ContextCompat.getColor(this, R.color.growth_blue),
                ContextCompat.getColor(this, R.color.growth_blue_soft)
            ) { startActivity(Intent(this, GrowthStoryActivity::class.java)) },
            Module(
                "使用记录",
                "今天每个模块分别用了多久；开了系统使用情况权限后，还能看到其他应用的时间",
                R.drawable.ic_usage,
                ContextCompat.getColor(this, R.color.growth_teal),
                ContextCompat.getColor(this, R.color.growth_teal_soft)
            ) { startActivity(Intent(this, UsageActivity::class.java)) },
            Module(
                "家长设置",
                "添加宠物、设置缺粮任务；生成二维码，在手机上批量补交最近 30 天",
                R.drawable.ic_guardian,
                ContextCompat.getColor(this, R.color.growth_purple),
                ContextCompat.getColor(this, R.color.growth_purple_soft)
            ) { startActivity(Intent(this, ParentGrowthActivity::class.java)) }
        )

        val cols = Prefs.columns  // 每行个数统一跟随设置里的「每行应用数」

        if (isPhonePortrait) {
            // 手机竖屏：图标在上的网格，每行个数跟随设置里的「每行应用数」
            binding.rowTop.visibility = ViewGroup.GONE
            binding.rowBottom.visibility = ViewGroup.GONE
            portraitScroll.visibility = ViewGroup.VISIBLE
            portraitList.removeAllViews()
            modules.chunked(cols).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(124f)
                    ).apply { setMargins(0, dp(4f), 0, dp(4f)) }
                }
                chunk.forEach { module ->
                    val view = layoutInflater.inflate(R.layout.item_growth_module, row, false)
                    view.layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                    )
                    bindModule(view, module)
                    row.addView(view)
                }
                // 不满一行时补空位，保证图标列对齐
                repeat(cols - chunk.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
                portraitList.addView(row)
            }
            portraitList.post {
                (portraitList.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
            }
            return
        }

        // 电视横屏：每行个数同样跟随设置，行数按模块数自适应、平分高度
        binding.rowBottom.visibility = ViewGroup.GONE
        binding.rowTop.orientation = LinearLayout.VERTICAL
        modules.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            }
            chunk.forEach { module ->
                val view = layoutInflater.inflate(R.layout.item_growth_module, row, false)
                view.layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                ).apply { setMargins(dp(8f), dp(6f), dp(8f), dp(6f)) }
                bindModule(view, module)
                row.addView(view)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            binding.rowTop.addView(row)
        }

        binding.rowTop.post {
            (binding.rowTop.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
    }

    private fun bindModule(view: android.view.View, module: Module) {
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
        // 应用页同款：整格不描框，只放大图标 + 底色加深一点，边框永远不会被行高裁掉
        view.iconFocus(card.iconWrap, scale = 1.2f) { on ->
            val c = if (on) {
                androidx.core.graphics.ColorUtils.blendARGB(module.soft, module.color, 0.30f)
            } else module.soft
            card.iconWrap.background = oval(c)
        }
        view.setOnClickListener { module.onClick() }
    }
}



