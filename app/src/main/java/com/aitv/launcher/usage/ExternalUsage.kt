package com.aitv.launcher.usage

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import java.util.Calendar

/**
 * 其他应用的使用时长：走系统的 UsageStats。
 *
 * 普通应用要用户手动开"使用情况访问权限"，没开时这里返回空，界面给出授权入口。
 * 只读汇总时长，不读具体内容。
 */
object ExternalUsage {

    data class AppUsage(val label: String, val pkg: String, val seconds: Long)

    fun hasPermission(ctx: Context): Boolean {
        return try {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ops.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    ctx.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    ctx.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (t: Throwable) {
            false
        }
    }

    fun openPermissionSettings(ctx: Context) {
        val intent = try {
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        } catch (t: Throwable) {
            Intent(Settings.ACTION_SETTINGS)
        }
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** 今天各外部应用的在前台时长，按长到短 */
    fun today(ctx: Context, limit: Int = 20, minSeconds: Long = 30): List<AppUsage> {
        if (!hasPermission(ctx)) return emptyList()
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val end = System.currentTimeMillis()
        val stats = try {
            val manager = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            manager.queryAndAggregateUsageStats(start, end)
        } catch (t: Throwable) {
            return emptyList()
        }
        val pm = ctx.packageManager
        val self = ctx.packageName
        return stats.values
            .asSequence()
            .filter { it.packageName != self && it.totalTimeInForeground / 1000 >= minSeconds }
            .sortedByDescending { it.totalTimeInForeground }
            .mapNotNull { stat ->
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(stat.packageName, 0)).toString()
                }.getOrNull() ?: return@mapNotNull null
                AppUsage(label, stat.packageName, stat.totalTimeInForeground / 1000)
            }
            .take(limit)
            .toList()
    }
}
