package com.aitv.launcher.voice

/**
 * 一句识别文本 → 一条可执行指令。
 *
 * 这里只做纯文本规则，不碰 Android 上下文，方便单测和排查；
 * 真正干活的是 VoiceExecutor。
 */
sealed class VoiceCommand {

    /** 打开 App 内的某个页面 */
    data class OpenPage(val page: Page) : VoiceCommand()

    /** 按名字启动已安装的第三方应用，label 是用户说的名字 */
    data class OpenApp(val label: String) : VoiceCommand()

    /** 直播相关：换台、按名字播频道 */
    data class Live(val action: LiveAction, val target: String = "") : VoiceCommand()

    /** 播放与音量控制 */
    data class Player(val action: PlayerAction, val value: Int = 0) : VoiceCommand()

    /** 时间 / 日期 / 天气这类直接播报的问答 */
    data class Tell(val text: String) : VoiceCommand()

    /** 大模型给出的自由回答，直接念出来 */
    data class Say(val text: String) : VoiceCommand()

    /** 大模型按「类型 / 模块 / 值」三元组解析出的设备操作，见 DeviceTools */
    data class Device(
        val type: String,
        val module: String,
        val value: String,
        val key: String = ""
    ) : VoiceCommand()

    /** 大模型直接点名调用某个工具（device_action / open_app / play_local_music …） */
    data class Tool(val name: String, val args: String) : VoiceCommand()

    /** 回到桌面 */
    object GoHome : VoiceCommand()

    /** 返回上一级 */
    object Back : VoiceCommand()

    /** 没听懂 */
    object Unknown : VoiceCommand()

    enum class Page(val title: String) {
        LIVE("直播"),
        MEDIA("媒体"),
        MUSIC("音乐"),
        VIDEO("影视"),
        GALLERY("相册"),
        GROWTH("成长"),
        APPS("应用"),
        SETTINGS("设置"),
        DOWNLOAD("下载"),
        BROWSER("浏览器")
    }

    enum class LiveAction { NEXT, PREV, BY_NAME, OPEN }

    enum class PlayerAction { PLAY_PAUSE, VOLUME_UP, VOLUME_DOWN, MUTE, VOLUME_SET }

    companion object {

        /** 唤醒词固定为「小智小智」，不再由设置页改写 */
        const val WAKE_WORD = "小智小智"

        /** 唤醒词常见同音写法：系统识别经常把「智」听成「志」「治」「致」 */
        private val WAKE_ALIASES = listOf(
            WAKE_WORD,
            "小智", "小志", "晓智", "小之", "小治", "小致", "小制",
            // 离线小模型远场识别常把这些音听错，实测出现过「角质」
            "角质", "小只", "小芝", "小枝", "小织", "晓志", "小值", "小植"
        )

        /**
         * 常驻监听用的限定词表。
         * 只放模型词表里真实存在的词：实测「小智」「小志」「角质」「你好」「喂」「嗨」「哎」可用，
         * 「晓智」「小之」这类不在词表里，塞进去会被忽略（无害但也没用）。
         * 限定词表后解码空间从几万词缩到几个词，同一段音频快约 20 倍。
         */
        fun wakeGrammar(): String {
            val words = listOf(WAKE_WORD, "小智", "小志", "角质")
                .filter { it.isNotBlank() }
                .distinct()
                .map { "\"$it\"" }
            return "[${words.joinToString(",")}]"
        }

        /** 去掉句首唤醒词和标点，剩下的是真正的指令 */
        fun stripWake(raw: String): String {
            var text = raw.trim()
            text = text.replace(Regex("[\\s，。,.、!！?？~～]+"), "")
            for (alias in WAKE_ALIASES.sortedByDescending { it.length }) {
                text = text.replace(alias, "")
            }
            // 「你好小智」「喂小智」这类前缀
            for (prefix in listOf("你好", "喂", "嗨", "嘿", "哎")) {
                if (text.startsWith(prefix)) text = text.removePrefix(prefix)
            }
            return text
        }

        fun containsWake(raw: String): Boolean {
            val text = raw.replace(Regex("[\\s，。,.、!！?？]+"), "")
            return WAKE_ALIASES.any { text.contains(it) }
        }

        fun parse(raw: String): VoiceCommand {
            val text = stripWake(raw)
            if (text.isBlank()) return Unknown

            // 1. 直播换台 / 指定频道
            if (matches(text, "上一台", "上一个台", "上个台", "前一台", "上一个频道", "上个频道", "切到上一个")) {
                return Live(LiveAction.PREV)
            }
            if (matches(text, "下一台", "下一个台", "下个台", "后一台", "下一个频道", "下个频道", "换个台", "换台", "切台")) {
                return Live(LiveAction.NEXT)
            }
            if (matches(text, "打开直播", "看直播", "打开电视", "看电视", "进直播", "直播")) {
                return OpenPage(Page.LIVE)
            }
            val channel = channelOf(text)
            if (channel.isNotBlank()) return Live(LiveAction.BY_NAME, channel)

            // 2. 设备工具常用指令：本地直接判，省一次模型往返
            tailOf(text, "播放视频", "打开视频", "看视频")?.let { return Device("播放", "本地视频", it) }
            tailOf(text, "播放音乐", "播放歌曲", "听歌", "放首歌")?.let { return Device("播放", "本地音乐", it) }
            tailOf(text, "换壁纸", "换个壁纸", "壁纸换成", "把壁纸换成")?.let { return Device("设置", "壁纸", it) }
            tailOf(text, "打开应用", "打开软件")?.let { return Device("打开", "应用", it) }

            // 2. 音量与播放
            if (matches(text, "音量加", "音量加一点", "大声点", "大点声", "调大音量", "声音大点", "音量大")) {
                return Player(PlayerAction.VOLUME_UP)
            }
            if (matches(text, "音量减", "音量减一点", "小声点", "小点声", "调小音量", "声音小点", "音量小")) {
                return Player(PlayerAction.VOLUME_DOWN)
            }
            if (matches(text, "静音", "闭嘴", "关掉声音", "别出声", "取消静音", "打开声音", "恢复声音")) {
                return Player(PlayerAction.MUTE)
            }
            Regex("音量(?:调到|设为|设置成|到)?(\\d{1,2})").find(text)?.let {
                val v = it.groupValues[1].toIntOrNull() ?: return@let
                return Player(PlayerAction.VOLUME_SET, v.coerceIn(0, 100))
            }
            if (matches(text, "暂停", "停一下", "别播了", "停止播放")) {
                return Player(PlayerAction.PLAY_PAUSE)
            }
            if (matches(text, "播放", "继续播", "开始播", "继续", "接着放")) {
                return Player(PlayerAction.PLAY_PAUSE)
            }

            // 3. 应用内页面
            pageJumpOf(text)?.let { return it }
            pageOf(text)?.let { return OpenPage(it) }

            // 4. 播报类问答
            if (text.contains("几点") || text.contains("时间")) return Tell("time")
            if (text.contains("几号") || text.contains("星期") || text.contains("礼拜") || text.contains("日期")) {
                return Tell("date")
            }
            if (text.contains("天气")) return Tell("weather")

            // 5. 系统动作
            if (matches(text, "回桌面", "回到桌面", "回主页", "回到主页", "回首页", "回到首页", "主页")) {
                return GoHome
            }
            if (matches(text, "返回", "退回去", "退出", "返回上一级")) return Back

            // 6. 剩下的都当应用名，交给 DeviceTools 去已安装列表里找
            return Device("打开", "应用", text)
        }

        private fun matches(text: String, vararg keywords: String): Boolean =
            keywords.any { text.contains(it) }

        /** 「打开萌宠家园」「进入音乐」→ 打开 / 模块 / 页内名称 */
        private fun pageJumpOf(text: String): VoiceCommand? {
            val head = listOf("打开", "进入", "进", "去", "看看", "看一下").firstOrNull { text.startsWith(it) } ?: return null
            val rest = text.removePrefix(head).trim()
            if (rest.isEmpty()) return null
            val growthPages = listOf(
                "萌宠家园", "开心农场", "单词消消乐", "知识挑战", "预习复习",
                "作业助手", "成长故事", "使用记录", "家长设置"
            )
            val mediaPages = listOf("视频", "影视", "音乐", "相册", "媒体")
            val target = growthPages.firstOrNull { rest.contains(it) }
                ?: mediaPages.firstOrNull { rest.contains(it) }
                ?: return null
            val module = if (growthPages.contains(target)) "成长" else "媒体"
            return Device("打开", module, target)
        }


        private fun tailOf(text: String, vararg prefixes: String): String? {
            val head = prefixes.firstOrNull { text.startsWith(it) } ?: return null
            return text.removePrefix(head).trim().takeIf { it.isNotEmpty() }
        }

        private fun pageOf(text: String): VoiceCommand.Page? = when {
            matches(text, "音乐", "听歌", "歌") -> Page.MUSIC
            matches(text, "媒体", "我的媒体") -> Page.MEDIA
            matches(text, "视频", "影视", "电影", "片") -> Page.VIDEO
            matches(text, "相册", "照片", "图片") -> Page.GALLERY
            matches(text, "成长", "宠物", "农场", "故事") -> Page.GROWTH
            matches(text, "应用", "全部应用", "所有应用") -> Page.APPS
            matches(text, "设置", "设置页") -> Page.SETTINGS
            matches(text, "下载") -> Page.DOWNLOAD
            matches(text, "浏览器", "上网", "网页") -> Page.BROWSER
            else -> null
        }

        /**
         * 「播放CCTV1」「放湖南卫视」「看中央五套」→ 频道名。
         * 只认中文台名，避免把普通句子误判成频道。
         */
        private fun channelOf(text: String): String {
            val head = listOf("播放", "放", "看", "切到", "换到", "调到", "打开")
            val hasHead = head.any { text.startsWith(it) }
            if (!hasHead) return ""
            var name = text
            for (h in head.sortedByDescending { it.length }) {
                if (name.startsWith(h)) {
                    name = name.removePrefix(h)
                    break
                }
            }
            name = name.removePrefix("频道").removePrefix("台")
            if (name.isBlank()) return ""
            val looksLikeChannel = Regex("(cctv|央视|中央|卫视|台|频道|综合|新闻|体育|电影|少儿|纪录|财经|电视剧)", RegexOption.IGNORE_CASE)
                .containsMatchIn(name)
            return if (looksLikeChannel) name else ""
        }
    }
}
