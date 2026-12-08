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
import com.aitv.launcher.ui.LiveActivity
import com.aitv.launcher.ui.MusicActivity
import com.aitv.launcher.ui.VideoPlayerActivity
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
        SETTING("设置");

        companion object {
            fun of(raw: String): Module? {
                val key = raw.trim()
                if (key.isEmpty()) return null
                val table = mapOf(
                    "应用" to APP, "打开应用" to APP,
                    "直播" to LIVE, "频道" to LIVE, "直播频道" to LIVE,
                    "本地视频" to VIDEO, "视频" to VIDEO,
                    "本地音乐" to MUSIC, "音乐" to MUSIC, "歌曲" to MUSIC,
                    "壁纸" to WALLPAPER, "桌面壁纸" to WALLPAPER,
                    "设置" to SETTING, "系统设置" to SETTING
                )
                table[key]?.let { return it }
                return entries.firstOrNull { it.name.equals(key, true) }
            }
        }
    }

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
                "打开=打开应用（模块固定为应用，值是应用名）；播放=看直播/播本地视频/播本地音乐；设置=换壁纸/改设置项",
                listOf("打开", "播放", "设置")
            ) + "," +
                prop(
                    "module", "string",
                    "应用=打开已安装应用；直播=按频道名看直播；本地视频=播放视频文件；本地音乐=播放歌曲；壁纸=换首页壁纸；设置=改设置项",
                    listOf("应用", "直播", "本地视频", "本地音乐", "壁纸", "设置")
                ) + "," +
                prop("value", "string", "应用名称 / 频道名 / 视频标题 / 歌名或歌手 / 图片名；设置模块也可写「变量名=值」") + "," +
                prop("key", "string", "设置项变量名，仅 module=设置 时必填，例如 城市、每行应用数、播放模式"),
            "\"type\",\"module\""
        )
        val items = listOf(
            deviceAction,
            tool("open_app", "打开电视或手机上已安装的应用", prop("value", "string", "应用名，例如 哔哩哔哩"), "\"value\""),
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
        appendLine("类型：打开（打开应用，模块固定为应用，值是应用名称）；播放（看直播 / 播本地视频 / 播本地音乐）；设置（换壁纸 / 改设置项）")
        appendLine("模块：应用、直播、本地视频、本地音乐、壁纸、设置")
        appendLine("值：应用名称、频道名、视频标题、歌名或歌手、图片名；设置模块填「变量名=值」")
        appendLine("统一用 device_action(type, module, value, key)；也可以直接调 open_app / play_live_channel / play_local_video / play_local_music / set_wallpaper / set_setting。")
        appendLine("示例：{\"type\":\"打开\",\"module\":\"应用\",\"value\":\"哔哩哔哩\"}；{\"type\":\"播放\",\"module\":\"直播\",\"value\":\"CCTV1\"}；{\"type\":\"设置\",\"module\":\"设置\",\"value\":\"西安\",\"key\":\"城市\"}")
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
        // 类型=打开 时模块固定就是应用，模型没填模块也能走通
        val module = call.module ?: if (call.kind == Kind.OPEN) Module.APP else null
        return try {
            when (module) {
                Module.APP -> openApp(activity, value)
                Module.LIVE -> playLive(activity, value)
                Module.VIDEO -> playVideo(activity, value)
                Module.MUSIC -> playMusic(activity, value)
                Module.WALLPAPER -> setWallpaper(activity, value)
                Module.SETTING -> applySetting(value, call.key)
                null -> Result(false, "没说是哪个模块：应用、直播、本地视频、本地音乐、壁纸、设置")
            }
        } catch (t: Throwable) {
            App.log("工具执行失败 $call：${t.javaClass.simpleName}")
            Result(false, "执行失败：${t.javaClass.simpleName}")
        }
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
