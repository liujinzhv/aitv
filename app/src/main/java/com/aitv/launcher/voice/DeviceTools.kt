package com.aitv.launcher.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.aitv.launcher.App
import com.aitv.launcher.Prefs
import com.aitv.launcher.launcher.AppRepo
import com.aitv.launcher.media.MediaIndex
import com.aitv.launcher.model.AudioTrack
import com.aitv.launcher.model.LiveChannel
import com.aitv.launcher.model.PhotoItem
import com.aitv.launcher.model.VideoItem
import com.aitv.launcher.player.MusicPlayer
import com.aitv.launcher.ui.AllAppsActivity
import com.aitv.launcher.ui.BrowserActivity
import com.aitv.launcher.ui.DownloadActivity
import com.aitv.launcher.ui.FarmActivity
import com.aitv.launcher.ui.GalleryActivity
import com.aitv.launcher.ui.GrowthActivity
import com.aitv.launcher.ui.GrowthStoryActivity
import com.aitv.launcher.ui.HomeworkActivity
import com.aitv.launcher.ui.LiveActivity
import com.aitv.launcher.ui.MainActivity
import com.aitv.launcher.ui.MediaActivity
import com.aitv.launcher.ui.MusicActivity
import com.aitv.launcher.ui.ParentGrowthActivity
import com.aitv.launcher.ui.PetHomeActivity
import com.aitv.launcher.ui.QuizActivity
import com.aitv.launcher.ui.SettingsActivity
import com.aitv.launcher.ui.UsageActivity
import com.aitv.launcher.ui.VideoActivity
import com.aitv.launcher.ui.VideoPlayerActivity
import com.aitv.launcher.ui.WordMatchActivity
import com.aitv.launcher.ui.WordStudyActivity
import com.aitv.launcher.util.WallpaperStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 大模型可调用的设备工具。
 *
 * 所有动作压成同一套三元组：类型（播放 / 设置）+ 模块（应用 / 直播 / 本地视频 /
 * 本地音乐 / 壁纸 / 设置）+ 值（应用名、频道名、视频名、歌名、图片名、设置值）。
 *
 * 对模型暴露两种形态：
 * 1. device_action —— 统一入口，三个参数直接对应上面的三元组；
 * 2. open_app / play_local_video / play_local_music / play_live_channel /
 *    set_wallpaper / set_setting —— 语义更清楚的分工具，内部也走同一条执行链。
 */
object DeviceTools {

    /** 类型 */
    enum class Kind(val label: String) {
        PLAY("播放"),
        OPEN("打开"),
        SET("设置");

        companion object {
            fun of(raw: String): Kind? = entries.firstOrNull {
                it.label == raw.trim() || it.name.equals(raw.trim(), true)
            }
        }
    }

    /** 模块 */
    enum class Module(val label: String) {
        APP("应用"),
        LIVE("直播"),
        VIDEO("本地视频"),
        MUSIC("本地音乐"),
        WALLPAPER("壁纸"),
        SETTING("设置"),
        GROWTH("成长"),
        MEDIA("媒体");

        companion object {
            fun of(raw: String): Module? {
                val key = raw.trim()
                if (key.isEmpty()) return null
                val table = mapOf(
                    "应用" to APP, "打开应用" to APP, "应用列表" to APP, "全部应用" to APP,
                    "直播" to LIVE, "频道" to LIVE, "直播频道" to LIVE,
                    "本地视频" to VIDEO, "视频" to VIDEO,
                    "本地音乐" to MUSIC, "音乐" to MUSIC, "歌曲" to MUSIC,
                    "壁纸" to WALLPAPER, "桌面壁纸" to WALLPAPER,
                    "设置" to SETTING, "系统设置" to SETTING, "设置页" to SETTING,
                    "成长" to GROWTH, "成长模块" to GROWTH,
                    "媒体" to MEDIA, "我的媒体" to MEDIA, "影视" to MEDIA
                )
                table[key]?.let { return it }
                return entries.firstOrNull { it.name.equals(key, true) }
            }
        }
    }

    /** 应用内页面的跳转目标：模块 + 页内名称 → Activity */
    private data class PageTarget(
        val module: Module?,
        val aliases: List<String>,
        val activity: Class<*>,
        val title: String
    )

    private val PAGES: List<PageTarget> = listOf(
        // 首页 / 桌面
        PageTarget(null, listOf("首页", "桌面", "主页", "回桌面"), MainActivity::class.java, "首页"),
        // 成长
        PageTarget(Module.GROWTH, listOf("成长", "成长首页"), GrowthActivity::class.java, "成长"),
        PageTarget(Module.GROWTH, listOf("萌宠家园", "宠物", "宠物乐园", "我的宠物"), PetHomeActivity::class.java, "萌宠家园"),
        PageTarget(Module.GROWTH, listOf("开心农场", "农场", "种菜"), FarmActivity::class.java, "开心农场"),
        PageTarget(Module.GROWTH, listOf("单词消消乐", "消消乐", "单词游戏"), WordMatchActivity::class.java, "单词消消乐"),
        PageTarget(Module.GROWTH, listOf("知识挑战", "知识问答", "答题"), QuizActivity::class.java, "知识挑战"),
        PageTarget(Module.GROWTH, listOf("预习复习", "单词学习", "背单词"), WordStudyActivity::class.java, "预习复习"),
        PageTarget(Module.GROWTH, listOf("作业助手", "作业"), HomeworkActivity::class.java, "作业助手"),
        PageTarget(Module.GROWTH, listOf("成长故事", "故事"), GrowthStoryActivity::class.java, "成长故事"),
        PageTarget(Module.GROWTH, listOf("使用记录", "用眼记录"), UsageActivity::class.java, "使用记录"),
        PageTarget(Module.GROWTH, listOf("家长设置", "家长中心"), ParentGrowthActivity::class.java, "家长设置"),
        // 媒体
        PageTarget(Module.MEDIA, listOf("媒体", "我的媒体", "媒体首页"), MediaActivity::class.java, "媒体"),
        PageTarget(Module.MEDIA, listOf("视频", "影视", "电影", "片库"), VideoActivity::class.java, "视频"),
        PageTarget(Module.MEDIA, listOf("音乐", "听歌", "歌曲库"), MusicActivity::class.java, "音乐"),
        PageTarget(Module.MEDIA, listOf("相册", "照片", "图片"), GalleryActivity::class.java, "相册"),
        // 直播 / 应用 / 设置 / 下载 / 浏览器
        PageTarget(Module.LIVE, listOf("直播", "直播首页", "频道墙", "电视台"), LiveActivity::class.java, "直播"),
        PageTarget(Module.APP, listOf("全部应用", "所有应用", "应用列表", "应用"), AllAppsActivity::class.java, "全部应用"),
        PageTarget(Module.SETTING, listOf("设置", "设置页", "系统设置"), SettingsActivity::class.java, "设置"),
        PageTarget(null, listOf("下载", "下载管理"), DownloadActivity::class.java, "下载"),
        PageTarget(null, listOf("浏览器", "上网", "网页"), BrowserActivity::class.java, "浏览器")
    )

    /** 执行结果：ok 表示动作真落地了，speech 是给小智念出来的一句话 */
    data class Result(val ok: Boolean, val speech: String)

    // ---------------------------------------------------------------- 给模型看的规格

    /**
     * OpenAI 风格 tools 数组（可直接塞进 /chat/completions 的 "tools" 字段）。
     * 统一入口 + 5 个语义化分工具，模型用哪种都行。
     */
    fun specsJson(): String {
        fun tool(name: String, desc: String, props: String, required: String): String =
            """{"type":"function","function":{"name":"$name","description":"$desc","parameters":{"type":"object","properties":{$props},"required":[$required]}}}"""

        val deviceAction = tool(
            "device_action",
            "统一的设备操作入口：按 类型/模块/值 三元组执行打开应用、看直播、播放本地视频、播放本地音乐、更换壁纸、修改设置",
            prop(
                "type", "string",
                "打开=打开应用或应用内页面（模块=成长/媒体时值是页内名称）；播放=看直播/播本地视频/播本地音乐；设置=换壁纸/改设置项",
                listOf("打开", "播放", "设置")
            ) + "," +
                prop(
                    "module", "string",
                    "应用=打开已安装应用或全部应用；成长=成长模块页面；媒体=媒体模块页面；直播=按频道名看直播；" +
                        "本地视频=播放视频文件；本地音乐=播放歌曲；壁纸=换首页壁纸；设置=改设置项",
                    listOf("应用", "成长", "媒体", "直播", "本地视频", "本地音乐", "壁纸", "设置")
                ) + "," +
                prop("value", "string", "应用名称 / 页内名称（如 萌宠家园、音乐）/ 频道名 / 视频标题 / 歌名或歌手 / 图片名；设置模块填设置值") + "," +
                prop("key", "string", "设置项变量名，仅 module=设置 时必填，例如 城市、每行应用数、播放模式"),
            "\"type\",\"module\""
        )
        val items = listOf(
            deviceAction,
            tool("open_app", "打开电视或手机上已安装的应用", prop("value", "string", "应用名，例如 哔哩哔哩"), "\"value\""),
            tool(
                "open_page", "打开应用内页面", prop("module", "string", "模块，例如 成长、媒体、应用、设置、直播", listOf("成长", "媒体", "应用", "设置", "直播")) + "," +
                    prop("value", "string", "页内名称，例如 萌宠家园、开心农场、音乐、相册"),
                "\"module\",\"value\""
            ),
            tool("play_live_channel", "按频道名播放直播", prop("value", "string", "频道名，例如 CCTV1、湖南卫视"), "\"value\""),
            tool("play_local_video", "播放本地视频文件", prop("value", "string", "视频标题或文件名，例如 小猪佩奇"), "\"value\""),
            tool("play_local_music", "播放本地音乐", prop("value", "string", "歌名或歌手名"), "\"value\""),
            tool("set_wallpaper", "把相册里的某张图片设为首页壁纸", prop("value", "string", "图片名或文件路径"), "\"value\""),
            tool(
                "set_setting", "修改设置项",
                prop("key", "string", "设置项变量名，例如 城市、每行应用数") + "," +
                    prop("value", "string", "设置项的新取值"),
                "\"key\",\"value\""
            )
        )
        return JSONArray(items).toString()
    }

    /** 喂给模型的系统提示：工具怎么用 + 当前电视上真实存在的值 */
    fun promptHint(context: Context): String = buildString {
        appendLine("你可以调用设备工具，参数一律是「类型 + 模块 + 值」：")
        appendLine("类型：打开（打开应用 / 应用内页面）；播放（看直播 / 播本地视频 / 播本地音乐）；设置（换壁纸 / 改设置项）")
        appendLine("模块：应用、成长、媒体、直播、本地视频、本地音乐、壁纸、设置")
        appendLine("值：应用名称、页内名称、频道名、视频标题、歌名或歌手、图片名；设置模块填设置值")
        appendLine("应用内页面示例：打开 成长/萌宠家园、成长/开心农场、成长/单词消消乐、成长/知识挑战、成长/预习复习、成长/作业助手、成长/成长故事、成长/使用记录、成长/家长设置；" +
            "媒体/视频、媒体/音乐、媒体/相册；应用/全部应用、设置/设置、直播/直播")
        appendLine("统一用 device_action(type, module, value, key)；也可以直接调 open_app / open_page / play_live_channel / play_local_video / play_local_music / set_wallpaper / set_setting。")
        appendLine("示例：{\"type\":\"打开\",\"module\":\"成长\",\"value\":\"萌宠家园\"}；{\"type\":\"打开\",\"module\":\"应用\",\"value\":\"哔哩哔哩\"}；{\"type\":\"播放\",\"module\":\"直播\",\"value\":\"CCTV1\"}；{\"type\":\"设置\",\"module\":\"设置\",\"value\":\"西安\",\"key\":\"城市\"}")
        val apps = runCatching { AppRepo.load(context).map { it.label }.distinct().take(40).joinToString("、") }
            .getOrDefault("")
        if (apps.isNotBlank()) appendLine("已安装应用：$apps")
        val channels = runCatching { MediaIndex.liveChannels().map { it.name }.distinct().take(40).joinToString("、") }
            .getOrDefault("")
        if (channels.isNotBlank()) appendLine("直播频道：$channels")
        val videos = runCatching { MediaIndex.videos().map { it.title }.distinct().take(30).joinToString("、") }
            .getOrDefault("")
        if (videos.isNotBlank()) appendLine("本地视频：$videos")
        val songs = runCatching { MediaIndex.audio().map { it.title }.distinct().take(30).joinToString("、") }
            .getOrDefault("")
        if (songs.isNotBlank()) appendLine("本地音乐：$songs")
        val photos = runCatching { MediaIndex.photos().map { it.name }.distinct().take(20).joinToString("、") }
            .getOrDefault("")
        if (photos.isNotBlank()) appendLine("相册图片：$photos")
        appendLine("可改的设置项：${SETTING_KEYS.keys.joinToString("、")}")
    }

    // ---------------------------------------------------------------- 模型回调入口

    /**
     * 按 OpenAI function calling 的返回落地：
     * name = 工具名，argumentsJson = 该工具的 arguments 字符串。
     */
    fun invoke(activity: Activity, name: String, argumentsJson: String): Result {
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val call = when (name.trim()) {
            "device_action", "device", "" -> Call(
                kind = Kind.of(args.optString("type")) ?: Kind.PLAY,
                module = Module.of(args.optString("module")),
                value = args.optString("value"),
                key = args.optString("key")
            )
            "open_app" -> Call(Kind.OPEN, Module.APP, args.optString("value").ifBlank { args.optString("app") }, "")
            "open_page" -> Call(Kind.OPEN, Module.of(args.optString("module")), args.optString("value"), "")
            "play_live_channel", "play_live" -> Call(Kind.PLAY, Module.LIVE, args.optString("value").ifBlank { args.optString("channel") }, "")
            "play_local_video", "play_video" -> Call(Kind.PLAY, Module.VIDEO, args.optString("value").ifBlank { args.optString("video") }, "")
            "play_local_music", "play_music" -> Call(Kind.PLAY, Module.MUSIC, args.optString("value").ifBlank { args.optString("song") }, "")
            "set_wallpaper" -> Call(Kind.SET, Module.WALLPAPER, args.optString("value").ifBlank { args.optString("image") }, "")
            "set_setting", "change_setting" -> Call(Kind.SET, Module.SETTING, args.optString("value"), args.optString("key"))
            else -> return Result(false, "没有这个工具：$name")
        }
        return run(activity, call)
    }

    /** 三元组调用：语音解析、网页接口都可以直接走这里 */
    fun run(activity: Activity, call: Call): Result {
        val value = call.value.trim()
        val kind = call.kind
        // 类型=打开 且没填模块时，按「应用」处理
        val module = call.module ?: if (kind == Kind.OPEN) Module.APP else null
        return try {
            // 打开：先看能不能对上应用内页面（成长/萌宠家园、媒体/音乐…），对不上再启动第三方应用
            if (kind == Kind.OPEN) {
                openPage(activity, module, value)?.let { return it }
                if (module == Module.SETTING) return Result(false, "找不到这个页面：设置 / $value")
                if (module == null || module == Module.APP) return openApp(activity, value)
                return Result(false, "不知道要打开${module.label}里的哪一个，请给一个页内名称")
            }
            when (module) {
                Module.APP -> openApp(activity, value)
                Module.LIVE -> playLive(activity, value)
                Module.VIDEO -> playVideo(activity, value)
                Module.MUSIC -> playMusic(activity, value)
                Module.WALLPAPER -> setWallpaper(activity, value)
                Module.SETTING -> applySetting(value, call.key)
                Module.GROWTH, Module.MEDIA ->
                    Result(false, "不知道要打开${module.label}里的哪一个，请给一个页内名称，例如 萌宠家园、音乐")
                null -> Result(false, "没说是哪个模块：应用、直播、成长、媒体、本地视频、本地音乐、壁纸、设置")
            }
        } catch (t: Throwable) {
            App.log("工具执行失败 $call：${t.javaClass.simpleName}")
            Result(false, "执行失败：${t.javaClass.simpleName}")
        }
    }

    /**
     * 打开应用内页面：模块 + 页内名称 → Activity。
     * 返回 null 表示没对上，交给上层继续按应用名处理。
     */
    private fun openPage(activity: Activity, module: Module?, value: String): Result? {
        if (value.isBlank()) {
            // 只给了模块：直接进该模块首页
            val home = PAGES.firstOrNull { it.module == module } ?: return null
            activity.startActivity(Intent(activity, home.activity))
            return Result(true, "打开${home.title}")
        }
        val key = normalize(value)
        val candidates = PAGES.filter { module == null || it.module == module }
        val hit = candidates.firstOrNull { p -> p.aliases.any { normalize(it) == key } }
            ?: candidates.firstOrNull { p ->
                p.aliases.any { a -> normalize(a).contains(key) || key.contains(normalize(a)) && normalize(a).length >= 2 }
            }
            ?: PAGES.firstOrNull { p -> p.aliases.any { normalize(it) == key } }
            ?: return null
        activity.startActivity(Intent(activity, hit.activity))
        return Result(true, "打开${hit.title}")
    }

    data class Call(val kind: Kind, val module: Module?, val value: String, val key: String = "")

    // ---------------------------------------------------------------- 具体动作

    private fun openApp(activity: Activity, raw: String): Result {
        val keyword = raw.replace("打开", "").replace("启动", "").replace("应用", "").trim()
        if (keyword.isEmpty()) return Result(false, "要打开哪个应用？")
        val apps = AppRepo.load(activity)
        val hit = apps.firstOrNull { it.label == keyword }
            ?: apps.firstOrNull { it.label.contains(keyword, true) }
            ?: apps.firstOrNull { keyword.contains(it.label, true) && it.label.length >= 2 }
            ?: return Result(false, "没找到叫 ${keyword} 的应用")
        return if (AppRepo.launch(activity, hit.packageName)) Result(true, "正在打开${hit.label}")
        else Result(false, "打不开${hit.label}")
    }

    private fun playLive(activity: Activity, name: String): Result {
        val channel = bestMatch(MediaIndex.liveChannels(), name) { it.name }
        val target = channel?.name ?: name
        activity.startActivity(
            Intent(activity, LiveActivity::class.java)
                .putExtra(LiveActivity.EXTRA_CHANNEL_NAME, target)
        )
        return if (target.isBlank()) Result(true, "打开直播") else Result(true, "播放 $target")
    }

    private fun playVideo(activity: Activity, name: String): Result {
        val list = MediaIndex.videos()
        if (list.isEmpty()) return Result(false, "还没有扫描到本地视频")
        val hit = bestMatch(list, name) { it.title }
            ?: return Result(false, "没找到叫 $name 的视频")
        activity.startActivity(
            Intent(activity, VideoPlayerActivity::class.java)
                .putExtra(VideoPlayerActivity.EXTRA_PATH, hit.path)
                .putExtra(VideoPlayerActivity.EXTRA_TITLE, hit.title)
        )
        return Result(true, "播放${hit.title}")
    }

    private fun playMusic(activity: Activity, name: String): Result {
        val list = MediaIndex.audio()
        if (list.isEmpty()) return Result(false, "还没有扫描到本地音乐")
        val hit = bestMatch(list, "${name}") { "${it.title} ${it.artist}" }
            ?: return Result(false, "没找到叫 $name 的歌")
        val tracks = list.toMutableList()
        val index = tracks.indexOfFirst { it.path == hit.path }.coerceAtLeast(0)
        MusicPlayer.play(activity, tracks, index)
        activity.startActivity(Intent(activity, MusicActivity::class.java))
        return Result(true, "播放${hit.title}")
    }

    private fun setWallpaper(activity: Activity, name: String): Result {
        val file = photoFile(activity, name)
            ?: return Result(false, "相册里没找到 $name")
        return if (WallpaperStore.setImageFromFile(activity, file)) Result(true, "壁纸已换成 $name")
        else Result(false, "换壁纸失败")
    }

    private fun photoFile(context: Context, name: String): File? {
        val direct = File(name)
        if (direct.isFile && direct.length() > 0) return direct
        val photos = MediaIndex.photos()
        val hit: PhotoItem? = bestMatch(photos, name) { "${it.name} ${File(it.path).name}" }
        return hit?.let { File(it.path) }?.takeIf { it.isFile }
    }

    private fun applySetting(rawValue: String, rawKey: String): Result {
        var value = rawValue.trim()
        var key = rawKey.trim()
        if (key.isEmpty() && value.contains("=")) {
            key = value.substringBefore("=").trim()
            value = value.substringAfter("=").trim()
        }
        if (key.isEmpty()) return Result(false, "要改哪个设置项？")
        val entry = SETTING_KEYS.entries.firstOrNull { it.key == key || it.value.name == key }
            ?: return Result(false, "设置里没有 $key")
        val name = entry.value.name
        return try {
            entry.value.write(value)
            Result(true, "已把 $name 设置为 $value")
        } catch (t: Throwable) {
            Result(false, "设置 $name 失败")
        }
    }

    /** 变量名（英文 key 或中文名）→ 中文名 + 写值函数 */
    private class Setting(val name: String, val write: (String) -> Unit)

    private val SETTING_KEYS: Map<String, Setting> = mapOf(
        "city" to Setting("城市") { Prefs.city = it },
        "columns" to Setting("每行应用数") { Prefs.columns = it.toIntOrNull() ?: Prefs.columns },
        "play_mode" to Setting("播放模式") { Prefs.playMode = if (it.contains("随机")) "shuffle" else "seq" },
        "lock_enabled" to Setting("智慧锁屏") { Prefs.lockEnabled = truthy(it) },
        "lock_timeout_min" to Setting("自动锁屏分钟") { Prefs.lockTimeoutMinutes = it.toIntOrNull() ?: 30 },
        "lock_difficulty" to Setting("锁屏难度") { Prefs.lockDifficulty = it },
        "lock_pin" to Setting("家长密码") {
            if (it.length == 4 && it.all { c -> c.isDigit() }) Prefs.lockPin = it
        },
        "idle_play_enabled" to Setting("空闲轮播") { Prefs.idlePlayEnabled = truthy(it) },
        "idle_play_minutes" to Setting("空闲多少分钟轮播") { Prefs.idlePlayMinutes = it.toIntOrNull() ?: 3 },
        "idle_slide_seconds" to Setting("每张照片停留秒数") { Prefs.idleSlideSeconds = it.toIntOrNull() ?: 8 },
        "auto_location" to Setting("自动定位") { Prefs.autoLocation = truthy(it) },
        "use_system_wallpaper" to Setting("跟随系统壁纸") { Prefs.useSystemWallpaper = truthy(it) },
        "ai_model" to Setting("大模型") { Prefs.aiModel = it },
        "ai_base_url" to Setting("大模型地址") { Prefs.aiBaseUrl = it },
        "music_dirs" to Setting("音乐目录") { Prefs.musicDirs = it },
        "video_dirs" to Setting("视频目录") { Prefs.videoDirs = it },
        "photo_dir" to Setting("相册目录") { Prefs.photoDir = it },
        "upload_port" to Setting("上传端口") { Prefs.uploadPort = it.toIntOrNull() ?: 8686 },
        "live_sources" to Setting("直播源") { Prefs.liveSources = it }
    )

    private fun truthy(raw: String): Boolean {
        val t = raw.trim().lowercase()
        return t in listOf("1", "true", "on", "开", "打开", "是", "启用", "开启")
    }

    // ---------------------------------------------------------------- 名字模糊匹配

    /** 「CCTV1」「cctv-1」「CCTV1 综合」都能对上；实在不行退化成包含关系 */
    private fun <T> bestMatch(items: List<T>, query: String, text: (T) -> String): T? {
        if (items.isEmpty()) return null
        val q = normalize(query)
        if (q.isEmpty()) return items.firstOrNull()
        items.firstOrNull { normalize(text(it)) == q }?.let { return it }
        items.firstOrNull { normalize(text(it)).contains(q) }?.let { return it }
        items.firstOrNull { q.contains(normalize(text(it))) && normalize(text(it)).length >= 2 }?.let { return it }
        // 拆词再比：'小猪佩奇第一季' vs '小猪佩奇 第1季'
        val parts = query.split(Regex("[\\s\\-_·,.，。]+")).map { normalize(it) }.filter { it.length >= 2 }
        for (part in parts) {
            items.firstOrNull { normalize(text(it)).contains(part) }?.let { return it }
        }
        return null
    }

    private fun normalize(raw: String): String {
        var s = raw.lowercase()
        s = s.substringBeforeLast('.') // 去掉扩展名
        return s.replace(Regex("[\\s\\-_·:：,，。()（）\\[\\]【】]+"), "")
    }

    // ---------------------------------------------------------------- JSON schema 小工具

    private fun prop(name: String, type: String, desc: String, enumValues: List<String>? = null): String {
        val body = StringBuilder("\"$name\":{\"type\":\"$type\",\"description\":\"")
        body.append(desc.replace("\"", "'"))
        body.append("\"")
        if (enumValues != null) {
            body.append(",\"enum\":[")
            body.append(enumValues.joinToString(",") { "\"$it\"" })
            body.append("]")
        }
        body.append("}")
        return body.toString()
    }
}
