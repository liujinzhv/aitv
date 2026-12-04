package com.aitv.launcher.ui

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityGrowthStoryBinding
import com.aitv.launcher.databinding.ItemGrowthWeekBinding
import com.aitv.launcher.databinding.ItemStorySummaryBinding
import com.aitv.launcher.growth.FarmStore
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.growth.Skins
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 成长故事：本学期每周的表现汇总，多只宠物时用顶部标签切换 */
class GrowthStoryActivity : BaseActivity() {

    private lateinit var binding: ActivityGrowthStoryBinding
    private var selectedPetId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGrowthStoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    private fun build() {
        val start = GrowthStore.semesterStart()
        val today = LocalDate.now()
        val end = GrowthStore.semesterEnd()
        val formatter = DateTimeFormatter.ofPattern("M月d日")
        binding.storySubtitle.text = if (GrowthStore.inVacation() && end != null) {
            "本学期 ${start.format(formatter)} - ${end.format(formatter)} 已结束 · 现在${GrowthStore.vacationLabel()} · 按自然周统计"
        } else {
            "本学期 ${start.format(formatter)} 开始 · 今天是 ${today.format(formatter)} · 按自然周（周一至周日）统计"
        }

        val pets = GrowthStore.pets()
        if (pets.isEmpty()) {
            binding.petTabs.removeAllViews()
            binding.summaryRow.removeAllViews()
            binding.summaryRow.addView(TextView(this).apply {
                text = "还没有宠物，先去家长设置里添加一只吧。"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            })
            binding.weekList.removeAllViews()
            return
        }

        if (selectedPetId == null || pets.none { it.id == selectedPetId }) {
            selectedPetId = pets.first().id
        }
        if (pets.size > 1) {
            binding.storySubtitle.append(" · 按遥控器 ← → 切换宠物")
        }
        buildTabs(pets)
        renderSelected(pets)
    }

    /** 顶部宠物标签：遥控器左右移动即可切换 */
    private fun buildTabs(pets: List<Pet>) {
        binding.petTabs.removeAllViews()
        pets.forEach { pet ->
            val tab = TextView(this).apply {
                text = "${pet.name} · ${pet.owner}"
                textSize = 14f
                gravity = android.view.Gravity.CENTER
                setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
                isFocusable = false
                isClickable = true
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
                setTextColor(ContextCompat.getColor(context, R.color.light_text))
                tag = pet.id
                isSelected = pet.id == selectedPetId
                setOnClickListener { select(pet.id) }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(6f), 0, dp(6f), 0)
            binding.petTabs.addView(tab, lp)
        }
    }

    /** 遥控器左右键直接切换宠物 */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val dir = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            if (dir != 0) {
                val pets = GrowthStore.pets()
                if (pets.size > 1) {
                    val idx = pets.indexOfFirst { it.id == selectedPetId }.coerceAtLeast(0)
                    val next = (idx + dir + pets.size) % pets.size
                    select(pets[next].id)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun select(petId: String) {
        if (selectedPetId == petId) return
        selectedPetId = petId
        for (i in 0 until binding.petTabs.childCount) {
            val v = binding.petTabs.getChildAt(i)
            v.isSelected = v.tag == petId
        }
        renderSelected(GrowthStore.pets())
    }

    private fun renderSelected(pets: List<Pet>) {
        val pet = pets.firstOrNull { it.id == selectedPetId } ?: pets.first()
        selectedPetId = pet.id

        binding.summaryRow.removeAllViews()
        val view = layoutInflater.inflate(R.layout.item_story_summary, binding.summaryRow, false)
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        val card = ItemStorySummaryBinding.bind(view)
        val stats = GrowthStore.stats(pet.id)
        card.summaryName.text = "${pet.name} · ${pet.petKind.label}"
        card.summaryStats.text = buildString {
            append("主人：${pet.owner}\n")
            if (stats == null || stats.recordedDays == 0) {
                append("本学期还没有提交记录")
            } else {
                append("已记录 ${stats.recordedDays} 天 · 上学 ${stats.schoolDays} 天 · 作业 ${stats.homeworkDays} 天\n")
                append("平均健康 ${stats.avgHealth} · 成长值 ${stats.xp}（Lv.${pet.level} ${pet.stage}）")
            }
        }
        card.summaryStats.setTextColor(
            ContextCompat.getColor(
                this,
                if ((stats?.avgHealth ?: 100) < 80) R.color.growth_red else R.color.light_text_dim
            )
        )
        card.summarySkins.text = "皮肤 ${pet.unlockedSkins}/4 · 当前 ${Skins.name(pet.petKind, pet.skinIndex)}"

        val rounds = QuizStore.roundStats(pet.id)
        val weak = QuizStore.weakCount(pet.id)
        card.summaryQuiz.text = buildString {
            append("答题：共 ${rounds.first} 轮 / ${rounds.second} 题")
            if (rounds.second > 0) append(" · 答对 ${rounds.third} 题（${rounds.third * 100 / rounds.second}%）")
            append(" · 欠缺知识点 ${weak} 个")
        }
        card.summaryFarm.text = FarmStore.summary(pet.id)
        binding.summaryRow.addView(view)

        binding.weekList.removeAllViews()
        val weeks = GrowthStore.weekStats().reversed()
        val formatter2 = DateTimeFormatter.ofPattern("M月d日")
        weeks.forEach { week ->
            val stat = week.pets.firstOrNull { it.petId == pet.id } ?: return@forEach
            val wv = layoutInflater.inflate(R.layout.item_growth_week, binding.weekList, false)
            val wc = ItemGrowthWeekBinding.bind(wv)
            wc.weekLabel.text = "第 ${week.index} 周"
            wc.weekRange.text = "${week.start.format(formatter2)} - ${week.end.format(formatter2)}"
            wc.weekPets.removeAllViews()
            val line = TextView(this).apply {
                text = if (stat.submitted == 0) {
                    "本周还没有记录"
                } else {
                    buildString {
                        append("提交 ${stat.submitted} 天 · 上学 ${stat.school} · 作业 ${stat.homework} · 平均健康 ${stat.avgHealth} · 成长 +${stat.xpGain}")
                        if (stat.examGood > 0) append(" · 考好 ${stat.examGood} 次")
                    }
                }
                textSize = 13f
                setPadding(0, dp(3f), 0, dp(3f))
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        when {
                            stat.submitted == 0 -> R.color.light_text_faint
                            stat.avgHealth < 80 -> R.color.growth_red
                            else -> R.color.light_text_dim
                        }
                    )
                )
            }
            wc.weekPets.addView(line)
            binding.weekList.addView(wv)
        }

        if (binding.weekList.childCount == 0) {
            binding.weekList.addView(TextView(this).apply {
                text = "这学期还没有开始记录"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
            })
        }
    }
}