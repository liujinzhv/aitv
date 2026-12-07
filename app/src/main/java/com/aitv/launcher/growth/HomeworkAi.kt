package com.aitv.launcher.growth

import android.util.Base64
import com.aitv.launcher.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 作业助手的大模型调用。
 *
 * 走的是本机 Ollama 的原生 /api/chat（只有这个接口能直接收 base64 图片），
 * 不是 OpenAI 兼容的 /v1/chat/completions——那个接口传图会 400。
 * 两步：先看图找错，再把判「答错」的题让模型复核一遍，减少冤枉孩子。
 */
object HomeworkAi {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** 把设置里的地址换算成 Ollama 原生对话地址，兼容填 /v1、/v1/chat/completions 的情况 */
    fun nativeEndpoint(): String {
        val base = Prefs.aiBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return ""
        return when {
            base.endsWith("/api/chat") -> base
            base.endsWith("/api") -> "$base/chat"
            base.contains("/v1/chat/completions") -> base.substringBefore("/v1/chat/completions") + "/api/chat"
            base.endsWith("/v1") -> base.removeSuffix("/v1") + "/api/chat"
            else -> "$base/api/chat"
        }
    }

    fun analyze(
        photo: File,
        subject: String,
        grade: String,
        note: String,
        pageCount: Int = 0,
        onResult: (ok: Boolean, items: List<HomeworkStore.Mistake>, message: String) -> Unit
    ) {
        if (Prefs.aiBaseUrl.isBlank() || Prefs.aiModel.isBlank()) {
            onResult(false, emptyList(), "大模型还没配置，先到设置里填地址和模型")
            return
        }
        val endpoint = nativeEndpoint()
        Thread {
            try {
                val image = Base64.encodeToString(photo.readBytes(), Base64.NO_WRAP)
                val userText = buildString {
                    if (subject.isNotBlank() || grade.isNotBlank()) {
                        append("科目：").append(subject.ifBlank { "未指定" })
                            .append("；年级：").append(grade.ifBlank { "未指定" }).append("。")
                    }
                    append("作业照片已按题目的先后顺序从上到下拼接成一张")
                    if (pageCount > 1) append("，一共 ").append(pageCount).append(" 页，不要漏看下面的页")
                    append("。请逐题检查，把未答和答错的都找出来。")
                    if (note.isNotBlank()) append("\n补充说明：").append(note)
                }
                val first = chat(endpoint, HomeworkStore.SYSTEM_PROMPT, userText, image)?.trim().orEmpty()
                android.util.Log.i("HomeworkAi", "reply=" + first.take(400))
                if (first.isBlank()) {
                    onResult(false, emptyList(), "模型这次没返回内容，请再点一次检查")
                    return@Thread
                }
                val items = HomeworkStore.parse(first)
                if (items.isEmpty()) {
                    onResult(true, emptyList(), "没发现未答或答错的题")
                    return@Thread
                }
                val wrong = items.filter { it.status == "答错" }
                val unchecked = items.filter { it.status != "答错" }
                val confirmed = if (wrong.isEmpty()) null else verify(endpoint, wrong)
                val keptWrong = when {
                    confirmed == null -> wrong            // 复核没解析出来，宁可保留，避免漏报
                    else -> wrong.filter { it.no in confirmed }
                }
                onResult(true, unchecked + keptWrong, "")
            } catch (t: Throwable) {
                onResult(false, emptyList(), "分析失败：${t.message ?: t.javaClass.simpleName}")
            }
        }.start()
    }

    /** 复核：只问题号，返回确实答错的题号集合 */
    private fun verify(endpoint: String, wrong: List<HomeworkStore.Mistake>): Set<String>? {
        val arr = JSONArray()
        wrong.forEach {
            arr.put(
                JSONObject()
                    .put("no", it.no)
                    .put("question", it.question)
                    .put("answer", it.answer)
                    .put("subject", it.subject)
            )
        }
        val reply = chat(endpoint, HomeworkStore.VERIFY_PROMPT, arr.toString(), null) ?: return null
        return HomeworkStore.parseWrongNos(reply)
    }

    private fun chat(endpoint: String, system: String, user: String, imageBase64: String?): String? {
        val systemMsg = JSONObject().put("role", "system").put("content", system)
        val userMsg = JSONObject().put("role", "user").put("content", user)
        if (imageBase64 != null) userMsg.put("images", JSONArray().put(imageBase64))
        val payload = JSONObject()
            .put("model", Prefs.aiModel)
            .put("stream", false)
            .put("options", JSONObject().put("temperature", 0.1).put("num_predict", 1600).put("num_ctx", 8192))
            .put("messages", JSONArray().put(systemMsg).put(userMsg))
            .toString()

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", "application/json")
        if (Prefs.aiApiKey.isNotBlank()) builder.addHeader("Authorization", "Bearer " + Prefs.aiApiKey)
        val request = builder
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("服务返回 ${resp.code}：${body.take(120)}")
            }
            return JSONObject(body).optJSONObject("message")?.optString("content")
        }
    }
}
