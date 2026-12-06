package com.aitv.launcher.usage

import android.content.Context
import com.aitv.launcher.data.AppDb
import com.aitv.launcher.util.Async
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 使用记录：谁在哪个模块待了多久。
 *
 * 只记本应用自己的页面（BaseActivity 在 onResume / onPause 里各调一次），
 * 一条记录 = 一次"进入页面到离开页面"。同一天按模块汇总就是当天的使用时长。
 * 外部应用不落库，看的时候用 [ExternalUsage] 现场查系统的使用统计。
 */
object UsageLog {

    private const val TABLE = "usage_log"

    data class Row(val module: String, val seconds: Long, val visits: Int)

    private data class Session(val module: String, val start: Long)

    /** 当前停留的页面；同一时间只会有一个，切页时被后一个覆盖 */
    private var session: Session? = null

    fun dayKey(time: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(time))

    /** 进入页面，开始计时 */
    fun begin(ctx: Context, module: String) {
        session = Session(module, System.currentTimeMillis())
    }

    /** 离开页面，把这一段的秒数写进库 */
    fun end(ctx: Context, module: String) {
        val current = session ?: return
        // 不是同一个页面的收尾（A 暂停晚于 B 恢复）就忽略，避免把 A 的时长记成 B
        if (current.module != module) {
            session = null
            return
        }
        session = null
        val now = System.currentTimeMillis()
        val seconds = (now - current.start) / 1000
        if (seconds <= 0) return
        val app = ctx.applicationContext
        Async.io {
            runCatching {
                AppDb.db().execSQL(
                    "INSERT INTO $TABLE (day, module, start_at, end_at, seconds) VALUES (?, ?, ?, ?, ?)",
                    arrayOf(dayKey(current.start), module, current.start, now, seconds)
                )
            }
        }
    }

    /** 某一天的模块汇总，按时长从多到少 */
    fun today(ctx: Context, day: String = dayKey()): List<Row> {
        val rows = ArrayList<Row>()
        runCatching {
            AppDb.db().rawQuery(
                "SELECT module, SUM(seconds), COUNT(*) FROM $TABLE WHERE day = ? " +
                    "AND module NOT IN ('使用记录', 'UsageActivity') GROUP BY module " +
                    "ORDER BY SUM(seconds) DESC",
                arrayOf(day)
            ).use { c ->
                while (c.moveToNext()) {
                    rows.add(Row(c.getString(0), c.getLong(1), c.getInt(2)))
                }
            }
        }
        return rows
    }

    /** 某一天的总时长（秒） */
    fun totalOf(rows: List<Row>): Long = rows.sumOf { it.seconds }

    fun formatDuration(seconds: Long): String {
        if (seconds < 60) return "${seconds}秒"
        val minutes = seconds / 60
        if (minutes < 60) return "${minutes}分钟"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0L) "${hours}小时" else "${hours}小时${rest}分"
    }

    /** 页面类名 → 中文模块名 */
    fun labelFor(cls: Class<*>): String = when (cls.simpleName) {
        "MainActivity" -> "首页"
        "LiveActivity" -> "电视直播"
        "VideoActivity" -> "影视"
        "VideoPlayerActivity" -> "视频播放"
        "MusicActivity" -> "音乐"
        "GalleryActivity" -> "相册"
        "PhotoViewActivity" -> "照片"
        "AllAppsActivity" -> "全部应用"
        "SettingsActivity" -> "设置"
        "GrowthActivity" -> "成长"
        "PetHomeActivity" -> "萌宠家园"
        "FarmActivity" -> "开心农场"
        "QuizActivity" -> "知识挑战"
        "WordMatchActivity" -> "单词消消乐"
        "WordQuizActivity" -> "错词练习"
        "WordStudyActivity" -> "预习复习"
        "HomeworkActivity" -> "作业助手"
        "GrowthStoryActivity" -> "成长故事"
        "ParentGrowthActivity" -> "家长设置"
        "BrowserActivity" -> "网页浏览"
        "DownloadActivity" -> "下载"
        "MediaActivity" -> "媒体"
        "LockScreenActivity" -> "锁屏答题"
        "IdleSlideshowActivity" -> "空闲相册"
        "VoiceActivity" -> "小智语音"
        "UsageActivity" -> "使用记录"
        else -> cls.simpleName ?: "其他"
    }
}
