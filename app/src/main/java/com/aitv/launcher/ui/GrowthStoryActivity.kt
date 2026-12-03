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
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Skins
import com.aitv.launcher.growth.WeekStat
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 成长故事：本学期每周的表现汇总，按宠物并列展示 */
class GrowthStoryActivity : Activity() {

    private lateinit var binding: ActivityGrowthStoryBinding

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

        binding.summaryRow.removeAllViews()
        val pets = GrowthStore.pets()
        if (pets.isEmpty()) {
            binding.summaryRow.addView(TextView(this).apply {
                text = "还没有宠物，先去家长设置里添加一只吧。"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            })
            return
        }

        pets.forEach { pet ->
            val view = layoutInflater.inflate(R.layout.item_story_summary, binding.summaryRow, false)
            view.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(6f), 0, dp(6f), 0)
            }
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
            binding.summaryRow.addView(view)
        }

        binding.weekList.removeAllViews()
        val weeks = GrowthStore.weekStats().reversed()
        val formatter2 = DateTimeFormatter.ofPattern("M月d日")
        weeks.forEach { week ->
            val view = layoutInflater.inflate(R.layout.item_growth_week, binding.weekList, false)
            val card = ItemGrowthWeekBinding.bind(view)
            card.weekLabel.text = "第 ${week.index} 周"
            card.weekRange.text = "${week.start.format(formatter2)} - ${week.end.format(formatter2)}"
            card.weekPets.removeAllViews()
            week.pets.forEach { stat ->
                val line = TextView(this).apply {
                    text = if (stat.submitted == 0) {
                        "${stat.name}（${stat.owner}）：本周还没有记录"
                    } else {
                        "${stat.name}（${stat.owner}）：提交 ${stat.submitted} 天 · 上学 ${stat.school} · " +
                            "作业 ${stat.homework} · 平均健康 ${stat.avgHealth} · 成长 +${stat.xpGain}" +
                            if (stat.examGood > 0) " · 考好 ${stat.examGood} 次" else ""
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
                card.weekPets.addView(line)
            }
            binding.weekList.addView(view)
        }

        if (weeks.isEmpty()) {
            binding.weekList.addView(TextView(this).apply {
                text = "这学期还没有开始记录"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
            })
        }
    }

    private fun weekRangeText(week: WeekStat): String = "${week.start} - ${week.end}"
}