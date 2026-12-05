package com.aitv.launcher.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityUsageBinding
import com.aitv.launcher.usage.ExternalUsage
import com.aitv.launcher.usage.UsageLog
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 使用记录：今天的在本应用各模块待了多久，开了系统"使用情况访问权限"后还能看其他应用的时长。
 * 数据来自 [UsageLog]（本应用页面）和 [ExternalUsage]（系统使用统计）。
 */
class UsageActivity : BaseActivity() {

    private lateinit var binding: ActivityUsageBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUsageBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.usageBack.setOnClickListener { finish() }
        binding.usageGrant.setOnClickListener {
            ExternalUsage.openPermissionSettings(this)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val day = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
        binding.usageSubtitle.text = day

        val selfRows = UsageLog.today(this)
        val apps = ExternalUsage.today(this)
        val granted = ExternalUsage.hasPermission(this)
        val total = UsageLog.totalOf(selfRows) + apps.sumOf { it.seconds }
        binding.usageTotal.text = "共 ${UsageLog.formatDuration(total)}"

        binding.usageSelfList.removeAllViews()
        if (selfRows.isEmpty()) {
            binding.usageSelfList.addView(hint("今天还没在本应用里逛过"))
        } else {
            val max = selfRows.maxOf { it.seconds }.coerceAtLeast(1)
            selfRows.forEach { row ->
                binding.usageSelfList.addView(
                    entry(row.module, "${UsageLog.formatDuration(row.seconds)} · ${row.visits} 次", row.seconds, max)
                )
            }
        }

        binding.usageAppList.removeAllViews()
        binding.usageGrant.visibility = if (granted) android.view.View.GONE else android.view.View.VISIBLE
        when {
            !granted -> binding.usageAppsHint.text =
                "系统默认不允许应用读取其他应用的使用时长。点上面的按钮打开「使用情况访问权限」，" +
                    "给智慧家庭TV 打开后再回来，就能看到电视上其他应用今天用了多久。"
            apps.isEmpty() -> binding.usageAppsHint.text = "今天还没有记录到其他应用的使用。"
            else -> {
                val max = apps.maxOf { it.seconds }.coerceAtLeast(1)
                apps.forEach { app ->
                    binding.usageAppList.addView(
                        entry(app.label, UsageLog.formatDuration(app.seconds), app.seconds, max)
                    )
                }
                binding.usageAppsHint.text = "时长来自系统使用统计，只记录前台停留时间，不读取应用内容。"
            }
        }

        binding.usageBack.post {
            if (binding.usageGrant.visibility == android.view.View.VISIBLE) {
                binding.usageGrant.requestFocus()
            } else {
                binding.usageBack.requestFocus()
            }
        }
    }

    private fun hint(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(context, R.color.light_text_faint))
        textSize = 13f
        setPadding(0, dp(6f), 0, dp(6f))
    }

    /** 一行：左边模块名，右边时长，下面一条按时长比例的横条 */
    private fun entry(title: String, detail: String, seconds: Long, max: Long): LinearLayout {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7f), 0, dp(7f))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.light_text))
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = detail
            setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
            textSize = 13f
        })
        item.addView(head)

        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(4f)
            ).apply { topMargin = dp(5f) }
        }
        val ratio = (seconds.toFloat() / max.toFloat()).coerceIn(0.04f, 1f)
        track.addView(android.view.View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2f).toFloat()
                setColor(ContextCompat.getColor(context, R.color.growth_teal))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, ratio)
        })
        track.addView(android.view.View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2f).toFloat()
                setColor(Color.parseColor("#1F000000"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - ratio)
        })
        item.addView(track)
        return item
    }
}

