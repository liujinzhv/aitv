package com.aitv.launcher.ai

import com.aitv.launcher.Prefs
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 大模型连接层：只做 OpenAI 风格的 /chat/completions 调用。
 * 配置来自设置页（地址 / 模型名 / Key），Key 只从 Prefs 取，不写日志、不回显。
 */
object AiClient {

    private const val JSON_TYPE = "application/json; charset=utf-8"

    /** 让模型常驻内存：Ollama 冷加载要 60 秒，语音场景等不起 */
    private const val KEEP_ALIVE = "30m"

    private fun buildRequest(payload: String): Request {
        val builder = Request.Builder()
            .url(endpoint())
            .addHeader("Content-Type", "application/json")
        if (needKey()) builder.addHeader("Authorization", "Bearer " + Prefs.aiApiKey)
        return builder.post(payload.toRequestBody(JSON_TYPE.toMediaType())).build()
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun isConfigured(): Boolean =
        Prefs.aiBaseUrl.isNotBlank() && Prefs.aiModel.isNotBlank()

    /** 本机 Ollama 不需要 Key；填了别的服务再带上 Authorization */
    private fun needKey(): Boolean = Prefs.aiApiKey.isNotBlank()

    /** 拼出完整的对话接口地址；用户只填到域名或 /v1 都能兼容 */
    fun endpoint(): String {
        val base = Prefs.aiBaseUrl.trim().trimEnd('/')
        if (base.isBlank()) return ""
        return when {
            base.endsWith("/chat/completions") -> base
            base.endsWith("/v1") -> "$base/chat/completions"
            else -> "$base/v1/chat/completions"
        }
    }

    /**
     * 发一句「你好」验证地址、模型名和 Key 是否可用。
     * 回调在主线程以外执行，调用方自己切线程。
     */
    fun test(onResult: (ok: Boolean, message: String) -> Unit) {
        if (Prefs.aiBaseUrl.isBlank()) {
            onResult(false, "还没填服务地址")
            return
        }
        if (Prefs.aiModel.isBlank()) {
            onResult(false, "还没填模型名称")
            return
        }
        if (Prefs.aiApiKey.isBlank()) {
            // 本机 Ollama 免 Key，这里不再拦
        }

        val payload = JSONObject()
            .put("model", Prefs.aiModel)
            .put("stream", false)
            .put("max_tokens", 160)
            .put("keep_alive", KEEP_ALIVE)
            .put("think", false)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", "你好，只回复两个字：可以"))
            )
            .toString()

        val request = buildRequest(payload)

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult(false, "连不上：${e.message ?: e.javaClass.simpleName}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    if (!resp.isSuccessful) {
                        onResult(false, "服务返回 ${resp.code}：${briefError(body)}")
                        return
                    }
                    val text = extractContent(body)
                    if (text.isBlank()) {
                        onResult(false, "已连通，但没解析到回复：${briefError(body)}")
                    } else {
                        onResult(true, "已连通，模型回复：$text")
                    }
                }
            }
        })
    }

    /** 语音指令用的短超时客户端：电视上等 30 秒等于「卡死」 */
    private val voiceClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 一次问答式调用，给语音指令解析用。
     * 回调在线程池里执行，调用方自己切回主线程；失败时 error 是一句能直接显示的话。
     */
    fun chat(
        systemPrompt: String,
        userText: String,
        maxTokens: Int = 420,
        onResult: (ok: Boolean, content: String, error: String) -> Unit
    ) = chatWith(voiceClient, systemPrompt, userText, maxTokens, onResult)

    /** 长回答用的客户端：出 10 道题要十几秒，不能用语音那个 12 秒超时 */
    private val longClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun chatLong(
        systemPrompt: String,
        userText: String,
        maxTokens: Int = 1200,
        onResult: (ok: Boolean, content: String, error: String) -> Unit
    ) = chatWith(longClient, systemPrompt, userText, maxTokens, onResult)

    private fun chatWith(
        http: OkHttpClient,
        systemPrompt: String,
        userText: String,
        maxTokens: Int,
        onResult: (ok: Boolean, content: String, error: String) -> Unit
    ) {
        if (!isConfigured()) {
            onResult(false, "", "大模型还没配置")
            return
        }
        val payload = JSONObject()
            .put("model", Prefs.aiModel)
            .put("stream", false)
            .put("max_tokens", maxTokens)
            .put("temperature", 0.2)
            .put("keep_alive", KEEP_ALIVE)
            .put("think", false)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userText))
            )
            .toString()

        val request = buildRequest(payload)

        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult(false, "", "连不上：${e.message ?: e.javaClass.simpleName}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    if (!resp.isSuccessful) {
                        onResult(false, "", "服务返回 ${resp.code}：${briefError(body)}")
                        return
                    }
                    val text = extractContent(body)
                    if (text.isBlank()) onResult(false, "", "没解析到回复：${briefError(body)}")
                    else onResult(true, text, "")
                }
            }
        })
    }

    private fun extractContent(body: String): String {
        return try {
            val root = JSONObject(body)
            val choices = root.optJSONArray("choices") ?: return ""
            val first = choices.optJSONObject(0) ?: return ""
            val message = first.optJSONObject("message")
            val content = message?.optString("content").orEmpty()
            if (content.isNotBlank()) content else first.optString("text").orEmpty()
        } catch (t: Throwable) {
            ""
        }
    }

    /** 错误信息只截一小段，避免把整页 HTML 或带 Key 的回显贴到界面上 */
    private fun briefError(body: String): String {
        val clean = body.replace("\n", " ").trim()
        if (clean.isEmpty()) return "（空响应）"
        return clean.take(160)
    }
}


