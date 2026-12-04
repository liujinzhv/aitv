package com.aitv.launcher

import android.content.Context

/**
 * 轻量偏好存储：所有设置项都落在 SharedPreferences，改完立即生效。
 */
object Prefs {

    private const val NAME = "mytv_prefs"

    /** 默认大模型：这台电脑上跑的 Ollama，电视和电脑在同一个局域网里 */
    const val DEFAULT_AI_BASE_URL = "http://192.168.1.15:11434/v1"
    const val DEFAULT_AI_MODEL = "mimo-v2.6"

    private val sp get() = App.ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var city: String
        get() = sp.getString("city", "西安") ?: "西安"
        set(value) = sp.edit().putString("city", value).apply()

    var latitude: Double
        get() = sp.getFloat("lat", 34.3416f).toDouble()
        set(value) = sp.edit().putFloat("lat", value.toFloat()).apply()

    var longitude: Double
        get() = sp.getFloat("lon", 108.9398f).toDouble()
        set(value) = sp.edit().putFloat("lon", value.toFloat()).apply()

    var tmdbKey: String
        get() = sp.getString("tmdb_key", "") ?: ""
        set(value) = sp.edit().putString("tmdb_key", value.trim()).apply()

    /** 多个目录用 ; 分隔，留空表示自动扫描所有存储卷 */
    var musicDirs: String
        get() = sp.getString("music_dirs", "") ?: ""
        set(value) = sp.edit().putString("music_dirs", value).apply()

    var videoDirs: String
        get() = sp.getString("video_dirs", "") ?: ""
        set(value) = sp.edit().putString("video_dirs", value).apply()

    /** 相册目录，同时也是手机上传的目标目录；留空自动选择 U 盘 */
    var photoDir: String
        get() = sp.getString("photo_dir", "") ?: ""
        set(value) = sp.edit().putString("photo_dir", value).apply()

    var uploadPort: Int
        get() = sp.getInt("upload_port", 8686)
        set(value) = sp.edit().putInt("upload_port", value).apply()

    var wallpaper: String
        get() = sp.getString("wallpaper", "") ?: ""
        set(value) = sp.edit().putString("wallpaper", value).apply()

    /** 首页背景图片，留空时使用内置「阖家团圆」默认图 */
    var wallpaperImage: String
        get() = sp.getString("wallpaper_image", "") ?: ""
        set(value) = sp.edit().putString("wallpaper_image", value.trim()).apply()

    var columns: Int
        get() = sp.getInt("columns", 5).coerceIn(4, 6)
        set(value) = sp.edit().putInt("columns", value.coerceIn(4, 6)).apply()

    var jptvPackage: String
        get() = sp.getString("jptv_pkg", "tv.android.jianpian.com") ?: "tv.android.jianpian.com"
        set(value) = sp.edit().putString("jptv_pkg", value.trim()).apply()

    var lastWeather: String
        get() = sp.getString("weather_json", "") ?: ""
        set(value) = sp.edit().putString("weather_json", value).apply()

    var lastWeatherAt: Long
        get() = sp.getLong("weather_at", 0L)
        set(value) = sp.edit().putLong("weather_at", value).apply()

    var lastScanAt: Long
        get() = sp.getLong("scan_at", 0L)
        set(value) = sp.edit().putLong("scan_at", value).apply()

    /** 天气按定位自动更新；关闭后使用手动城市/经纬度 */
    var autoLocation: Boolean
        get() = sp.getBoolean("loc_auto", true)
        set(value) = sp.edit().putBoolean("loc_auto", value).apply()

    var locationAt: Long
        get() = sp.getLong("loc_at", 0L)
        set(value) = sp.edit().putLong("loc_at", value).apply()

    /** 顺序播放 seq / 随机播放 shuffle */
    var playMode: String
        get() = sp.getString("play_mode", "seq") ?: "seq"
        set(value) = sp.edit().putString("play_mode", value).apply()

    /** 直播源，一行一个 m3u / m3u8 地址或本地路径 */
    var liveSources: String
        get() = sp.getString("live_sources", "") ?: ""
        set(value) = sp.edit().putString("live_sources", value).apply()

    /** 直播频道信息缓存：[{name,url,group,logo,index}] */
    var liveChannels: String
        get() = sp.getString("live_channels", "[]") ?: "[]"
        set(value) = sp.edit().putString("live_channels", value).apply()

    var liveChannelsAt: Long
        get() = sp.getLong("live_channels_at", 0L)
        set(value) = sp.edit().putLong("live_channels_at", value).apply()

    /** 直播收藏频道 JSON：[{name,url,group,logo,index}] */
    var liveFavorites: String
        get() = sp.getString("live_favorites", "[]") ?: "[]"
        set(value) = sp.edit().putString("live_favorites", value).apply()

    /** 首页网站收藏 JSON：[{name,url}] */
    var bookmarks: String
        get() = sp.getString("bookmarks", "[]") ?: "[]"
        set(value) = sp.edit().putString("bookmarks", value).apply()

    /** 自定义歌单 JSON：[{name,paths:[...]}] */
    var playlists: String
        get() = sp.getString("playlists", "[]") ?: "[]"
        set(value) = sp.edit().putString("playlists", value).apply()

    /** 智慧锁屏总开关 */
    var lockEnabled: Boolean
        get() = sp.getBoolean("lock_enabled", false)
        set(value) = sp.edit().putBoolean("lock_enabled", value).apply()

    /** 自动锁屏分钟数；0 表示不自动锁 */
    var lockTimeoutMinutes: Int
        get() = sp.getInt("lock_timeout_min", 30).coerceIn(0, 240)
        set(value) = sp.edit().putInt("lock_timeout_min", value.coerceIn(0, 240)).apply()

    /** 解锁难度：学前、小班/中班/大班、一年级至九年级、高一至高三 */
    /** 解锁难度：留空表示跟随孩子年级（多个孩子取最大年级），可在设置里手动指定 */
    var lockDifficulty: String
        get() = sp.getString("lock_difficulty", "") ?: ""
        set(value) = sp.edit().putString("lock_difficulty", value.trim()).apply()

    /** 家长 4 位数字密码，用于忘记答案时绕过 */
    var lockPin: String
        get() = sp.getString("lock_pin", "1234") ?: "1234"
        set(value) = sp.edit().putString("lock_pin", value.trim()).apply()

    /** 主页空闲时自动播放相册（仅在未开启智慧锁屏时生效） */
    var idlePlayEnabled: Boolean
        get() = sp.getBoolean("idle_play_enabled", true)
        set(value) = sp.edit().putBoolean("idle_play_enabled", value).apply()

    /** 空闲多少分钟后开始轮播 */
    var idlePlayMinutes: Int
        get() = sp.getInt("idle_play_minutes", 3).coerceIn(1, 60)
        set(value) = sp.edit().putInt("idle_play_minutes", value.coerceIn(1, 60)).apply()

    /** 每张照片停留秒数 */
    var idleSlideSeconds: Int
        get() = sp.getInt("idle_slide_seconds", 8).coerceIn(4, 30)
        set(value) = sp.edit().putInt("idle_slide_seconds", value.coerceIn(4, 30)).apply()

    /** 电视开机后是否立即进入智慧锁屏 */
    var lockOnBoot: Boolean
        get() = sp.getBoolean("lock_on_boot", true)
        set(value) = sp.edit().putBoolean("lock_on_boot", value).apply()

    /** 上次从 Gitee 检查发布版本的时间，用于 24 小时节流 */
    var updateCheckedAt: Long
        get() = sp.getLong("update_checked_at", 0L)
        set(value) = sp.edit().putLong("update_checked_at", value).apply()

    /** 正在后台下载的 DownloadManager 任务 id，-1 表示没有 */
    var pendingDownloadId: Long
        get() = sp.getLong("pending_download_id", -1L)
        set(value) = sp.edit().putLong("pending_download_id", value).apply()

    /** 已下载完成、等待拉起系统安装器的 APK 绝对路径 */
    var pendingApkPath: String
        get() = sp.getString("pending_apk_path", "").orEmpty()
        set(value) = sp.edit().putString("pending_apk_path", value).apply()

    /** 最近一次下载完成的 APK 路径，用于给用户提示手动安装 */
    var lastApkPath: String
        get() = sp.getString("last_apk_path", "").orEmpty()
        set(value) = sp.edit().putString("last_apk_path", value).apply()

    /** 拉起安装器时应用的版本号；如果返回后版本没变，说明系统未完成安装 */
    var installAttemptVersion: String
        get() = sp.getString("install_attempt_version", "").orEmpty()
        set(value) = sp.edit().putString("install_attempt_version", value).apply()

    /** 下载完成通知/手动安装提示是否待展示 */
    var manualInstallNotice: Boolean
        get() = sp.getBoolean("manual_install_notice", false)
        set(value) = sp.edit().putBoolean("manual_install_notice", value).apply()

    /** 大模型服务地址，兼容 OpenAI 风格的 /chat/completions 接口；默认指向本机 Ollama */
    var aiBaseUrl: String
        get() = sp.getString("ai_base_url", "").orEmpty().trim().ifBlank { DEFAULT_AI_BASE_URL }
        set(value) = sp.edit().putString("ai_base_url", value.trim().trimEnd('/')).apply()

    /** 大模型名称，默认是这台电脑上 Ollama 拉下来的模型 */
    var aiModel: String
        get() = sp.getString("ai_model", "").orEmpty().trim().ifBlank { DEFAULT_AI_MODEL }
        set(value) = sp.edit().putString("ai_model", value.trim()).apply()

    /**
     * 大模型 API Key。
     * 落盘时做过一次异或 + Base64 变形，避免明文躺在 SharedPreferences 里；
     * 界面上永远只显示打码后的尾巴，不显示完整 Key。
     */
    var aiApiKey: String
        get() = AiKeyCodec.decode(sp.getString("ai_api_key", "") ?: "")
        set(value) = sp.edit().putString("ai_api_key", AiKeyCodec.encode(value.trim())).apply()

    /** 小智语音：是否常驻监听唤醒词（默认关闭，需要时到设置里打开） */
    var voiceWakeEnabled: Boolean
        get() = sp.getBoolean("voice_wake_enabled", false)
        set(value) = sp.edit().putBoolean("voice_wake_enabled", value).apply()

    /** 只用于「默认关闭常驻唤醒」这次升级的一次性迁移标记 */
    var wakeOffMigrated: Boolean
        get() = sp.getBoolean("wake_off_migrated", false)
        set(value) = sp.edit().putBoolean("wake_off_migrated", value).apply()

    /** 唤醒词，默认「小智」；识别时连同常见同音写法一起匹配 */
    var voiceWakeWord: String
        get() = sp.getString("voice_wake_word", "小智") ?: "小智"
        set(value) = sp.edit().putString("voice_wake_word", value.trim()).apply()

    /** 识别方式：system 系统语音识别 / cloud 云端识别（OpenAI 兼容 /audio/transcriptions） */
    var voiceAsrMode: String
        get() = sp.getString("voice_asr_mode", "system") ?: "system"
        set(value) = sp.edit().putString("voice_asr_mode", value.trim()).apply()

    /** 云端识别模型名，例如 whisper-1、FunAudioLLM/SenseVoiceSmall */
    var voiceAsrModel: String
        get() = sp.getString("voice_asr_model", "whisper-1") ?: "whisper-1"
        set(value) = sp.edit().putString("voice_asr_model", value.trim()).apply()

    /** 唤醒和执行指令时是否语音播报 */
    var voiceTtsEnabled: Boolean
        get() = sp.getBoolean("voice_tts_enabled", true)
        set(value) = sp.edit().putBoolean("voice_tts_enabled", value).apply()

    /**
     * 本地规则听不出来时，把整句话交给设置页里配置的大模型去理解。
     * 常见指令（换台、音量、打开页面）仍然走本地规则，保证响应速度。
     */
    var voiceAiEnabled: Boolean
        get() = sp.getBoolean("voice_ai_enabled", true)
        set(value) = sp.edit().putBoolean("voice_ai_enabled", value).apply()

    /** 给设置页用的打码展示：sk-abcd****wxyz 这种形式 */
    fun maskedAiKey(): String {
        val key = aiApiKey
        if (key.isBlank()) return "未配置"
        if (key.length <= 8) return "****"
        return key.take(4) + "****" + key.takeLast(4)
    }
}

/** Key 的落盘变形，只为不出现明文，不做安全承诺 */
internal object AiKeyCodec {

    private const val SALT = 0x5A

    fun encode(raw: String): String {
        if (raw.isEmpty()) return ""
        val bytes = raw.toByteArray(Charsets.UTF_8)
        val mixed = ByteArray(bytes.size) { (bytes[it].toInt() xor SALT).toByte() }
        return android.util.Base64.encodeToString(mixed, android.util.Base64.NO_WRAP)
    }

    fun decode(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            val mixed = android.util.Base64.decode(stored, android.util.Base64.NO_WRAP)
            String(ByteArray(mixed.size) { (mixed[it].toInt() xor SALT).toByte() }, Charsets.UTF_8)
        } catch (t: Throwable) {
            ""
        }
    }
}

