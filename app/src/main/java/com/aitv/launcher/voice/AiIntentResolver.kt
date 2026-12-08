package com.aitv.launcher.voice

import android.content.Context
import com.aitv.launcher.Prefs
import com.aitv.launcher.ai.AiClient
import com.aitv.launcher.launcher.AppRepo
import org.json.JSONObject

/**
 * 把「本地规则听不出来的一句话」交给设置页里配置的大模型，让它回一条指令 JSON。
 *
 * 只在本地规则落到 OpenApp 兜底时才走这里：换台、音量、开页面这些高频指令
 * 仍然由 VoiceCommand 本地判，几毫秒就执行，不必等一次网络往返。
 */
object AiIntentResolver {

    fun available(context: Context): Boolean =
        Prefs.voiceAiEnabled && AiClient.isConfigured()

    /**
     * 异步解析，回调可能在线程池里，调用方自己切主线程。
     * 返回 null 表示大模型没听懂 / 请求失败，调用方退回本地兜底逻辑。
     */
    fun resolve(context: Context, text: String, onResult: (VoiceCommand?) -> Unit) {
        val app = context.applicationContext
        Thread {
            val result = runCatching { ask(app, text) }.getOrElse { null }
            if (result == null) {
                com.aitv.launcher.App.log("大模型没给出可用指令：$text")
            } else {
                com.aitv.launcher.App.log("大模型解析：$text → $result")
            }
            onResult(result)
        }.start()
    }

    private fun ask(context: Context, text: String): VoiceCommand? {
        val system = buildPrompt(context)
        val latch = java.util.concurrent.CountDownLatch(1)
        var finished = false
        var command: VoiceCommand? = null
        AiClient.chat(system, text, 420) { ok, content, error ->
            if (!ok) {
                com.aitv.launcher.App.log("大模型调用失败：$error")
            } else {
                command = parse(content)
            }
            finished = true
            latch.countDown()
        }
        // chat 的回调在 OkHttp 线程上，这里等它回来；超时就直接放弃走本地兜底
        latch.await(14, java.util.concurrent.TimeUnit.SECONDS)
        return if (finished) command else null
    }

    private fun buildPrompt(context: Context): String {
        val pages = VoiceCommand.Page.entries.joinToString("、") { "${it.name.lowercase()}=${it.title}" }
        val apps = runCatching {
            AppRepo.load(context).map { it.label }.distinct().take(40).joinToString("、")
        }.getOrDefault("")
        return buildString {
            appendLine("你是电视助手「小智」的指令解析器。把用户的一句话转成一条 JSON，只输出 JSON，不要解释、不要代码块。")
            appendLine("可用动作：")
            appendLine("{\"action\":\"open_page\",\"page\":\"页面代码\"}  页面代码：$pages")
            appendLine("{\"action\":\"open_app\",\"app\":\"应用名\"}")
            appendLine("{\"action\":\"live\",\"live\":\"next\"} 或 {\"action\":\"live\",\"live\":\"prev\"} 或 {\"action\":\"live\",\"live\":\"name\",\"name\":\"频道名\"}")
            appendLine("{\"action\":\"volume\",\"volume\":\"up\"|\"down\"|\"mute\"|\"set\",\"value\":0到100}")
            appendLine("{\"action\":\"play_pause\"}")
            appendLine("{\"action\":\"home\"} 或 {\"action\":\"back\"}")
            appendLine("{\"action\":\"tell\",\"tell\":\"time\"|\"date\"|\"weather\"}")
            appendLine("{\"action\":\"say\",\"text\":\"回答内容\"}")
            appendLine("{\"action\":\"device\",\"type\":\"打开|播放|设置\",\"module\":\"应用|直播|本地视频|本地音乐|壁纸|设置\",\"value\":\"应用名/频道名/视频标题/歌名/图片名/设置值\",\"key\":\"设置变量名\"}")
            appendLine("{\"action\":\"tool\",\"tool\":\"工具名\",\"arguments\":{...}}  可用工具名见下方工具说明")
            appendLine("规则：能对上上面任何动作就输出对应动作；用户是闲聊、提问、问知识，就用 say，回答要口语化、简短，不超过 40 个字。")
            if (apps.isNotBlank()) appendLine("电视上已安装的应用：$apps")
            appendLine(DeviceTools.promptHint(context))
        }
    }

    /** 模型偶尔会包 ```json 或加解释，这里只抠第一个大括号到最后一个大括号 */
    private fun parse(raw: String): VoiceCommand? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        return when (json.optString("action").trim().lowercase()) {
            "open_page" -> pageOf(json.optString("page"))?.let { VoiceCommand.OpenPage(it) }
            "open_app" -> json.optString("app").trim().takeIf { it.isNotBlank() }?.let { VoiceCommand.OpenApp(it) }
            "live" -> when (json.optString("live").trim().lowercase()) {
                "next" -> VoiceCommand.Live(VoiceCommand.LiveAction.NEXT)
                "prev", "previous" -> VoiceCommand.Live(VoiceCommand.LiveAction.PREV)
                "name" -> json.optString("name").trim().takeIf { it.isNotBlank() }
                    ?.let { VoiceCommand.Live(VoiceCommand.LiveAction.BY_NAME, it) }
                else -> null
            }
            "volume" -> when (json.optString("volume").trim().lowercase()) {
                "up" -> VoiceCommand.Player(VoiceCommand.PlayerAction.VOLUME_UP)
                "down" -> VoiceCommand.Player(VoiceCommand.PlayerAction.VOLUME_DOWN)
                "mute" -> VoiceCommand.Player(VoiceCommand.PlayerAction.MUTE)
                "set" -> VoiceCommand.Player(
                    VoiceCommand.PlayerAction.VOLUME_SET,
                    json.optInt("value", 30).coerceIn(0, 100)
                )
                else -> null
            }
            "play_pause" -> VoiceCommand.Player(VoiceCommand.PlayerAction.PLAY_PAUSE)
            "home" -> VoiceCommand.GoHome
            "back" -> VoiceCommand.Back
            "tell" -> when (json.optString("tell").trim().lowercase()) {
                "time" -> VoiceCommand.Tell("time")
                "date" -> VoiceCommand.Tell("date")
                "weather" -> VoiceCommand.Tell("weather")
                else -> null
            }
            "say" -> json.optString("text").trim().takeIf { it.isNotBlank() }
                ?.let { VoiceCommand.Say(it.take(80)) }
            "device" -> VoiceCommand.Device(
                type = json.optString("type").trim(),
                module = json.optString("module").trim(),
                value = json.optString("value").trim(),
                key = json.optString("key").trim()
            )
            "tool" -> {
                val name = json.optString("tool").trim()
                if (name.isBlank()) null
                else VoiceCommand.Tool(name, (json.optJSONObject("arguments") ?: JSONObject()).toString())
            }
            else -> null
        }
    }

    private fun pageOf(code: String): VoiceCommand.Page? {
        val key = code.trim().uppercase()
        return VoiceCommand.Page.entries.firstOrNull { it.name == key }
    }
}

