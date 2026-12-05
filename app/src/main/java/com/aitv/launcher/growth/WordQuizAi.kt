package com.aitv.launcher.growth

import com.aitv.launcher.ai.AiClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * 错词练习的大模型出题：把「年级 + 学段 + 错词清单」发给模型，让它出四选一小题。
 *
 * 隐私约束：只发年级、学段和单词本身（单词、中文意思、错几次），
 * 不带孩子姓名、宠物名、设备信息。
 *
 * 模型不可用或返回格式不对时，用错词 + 同段词库现场拼「选中文意思」的题兜底，保证能练。
 */
object WordQuizAi {

    data class Question(
        val q: String,
        val options: List<String>,
        val answer: Int,
        val en: String,
        val cn: String
    )

    fun ready(): Boolean = AiClient.isConfigured()

    fun generate(
        gradeLabel: String,
        stage: String,
        words: List<WordStore.Mistake>,
        count: Int = 5,
        onResult: (questions: List<Question>, fromAi: Boolean, note: String) -> Unit
    ) {
        val picked = words.take(12)
        if (picked.isEmpty()) {
            onResult(emptyList(), false, "")
            return
        }
        if (!ready()) {
            onResult(fallback(picked, count), false, "大模型未配置，已用错词现场出题")
            return
        }
        val system = "你是英语老师。只输出 JSON 数组，不要解释，不要代码块。\n" +
            "每道题格式：{\"q\":\"题干\",\"o\":[\"选项1\",\"选项2\",\"选项3\",\"选项4\"],\"a\":正确选项下标0-3,\"en\":\"考的单词\",\"cn\":\"该单词中文\"}"
        val user = buildString {
            append("学段：$stage；年级：$gradeLabel。")
            append("这是孩子之前配错过的单词（单词 - 中文 - 错了n次）：\n")
            picked.forEachIndexed { index, w ->
                append("${index + 1}. ${w.en} - ${w.cn} - 错${w.wrong}次\n")
            }
            append("请出 $count 道四选一小题，题干可以用「___」挖空句子、也可以用中文释义选单词、或英文选中文，")
            append("选项要简短，答案唯一，难度符合该年级；每题只考上面的一个单词，en 填该单词。")
        }
        AiClient.chatLong(system, user, 1200) { ok, content, error ->
            if (!ok) {
                com.aitv.launcher.App.log("错词出题失败：$error")
                onResult(fallback(picked, count), false, "大模型没连上（$error），已用错词现场出题")
                return@chatLong
            }
            val parsed = parse(content)
            if (parsed.isEmpty()) {
                onResult(fallback(picked, count), false, "模型返回格式不对，已用错词现场出题")
            } else {
                onResult(parsed.take(count), true, "由大模型按年级和错词出题")
            }
        }
    }

    private fun parse(raw: String): List<Question> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val array = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Question>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val q = item.optString("q").trim()
            val ops = item.optJSONArray("o") ?: continue
            val options = (0 until ops.length()).map { ops.optString(it).trim() }.filter { it.isNotBlank() }
            if (q.isBlank() || options.size < 2) continue
            val answer = parseAnswer(item, options) ?: continue
            out.add(
                Question(
                    q = q,
                    options = options.take(4),
                    answer = answer,
                    en = item.optString("en").trim(),
                    cn = item.optString("cn").trim()
                )
            )
        }
        return out
    }

    private fun parseAnswer(item: JSONObject, options: List<String>): Int? {
        val rawAnswer = item.opt("a")
        if (rawAnswer is Number) return rawAnswer.toInt().takeIf { it in options.indices }
        val text = item.optString("a").trim().uppercase()
        if (text.isEmpty()) return null
        val letter = "ABCD".indexOf(text.first())
        if (letter in options.indices) return letter
        val index = options.indexOfFirst { it == text }
        return if (index >= 0) index else null
    }

    /**
     * 离线兜底：每个错词出一道「选出正确中文意思」，干扰项从同段词库里随机取，
     * 不联网也能复习。
     */
    fun fallback(words: List<WordStore.Mistake>, count: Int): List<Question> {
        if (words.isEmpty()) return emptyList()
        val poolCn = runCatching {
            val stage = words.firstOrNull()?.stage.orEmpty()
            val ctx = com.aitv.launcher.App.ctx
            if (stage.isNotBlank()) WordBank.entries(ctx, stage, null).map { it.cn }.distinct() else emptyList()
        }.getOrDefault(emptyList())

        val out = ArrayList<Question>()
        words.take(count).forEach { w ->
            val distractors = ArrayList<String>()
            poolCn.shuffled().forEach { cn ->
                if (distractors.size < 3 && cn != w.cn && cn != w.en) distractors.add(cn)
            }
            if (distractors.size < 3) {
                listOf("苹果", "学校", "老师", "窗户", "雨伞", "图书馆", "笔记本", "暑假").forEach {
                    if (distractors.size < 3 && it != w.cn) distractors.add(it)
                }
            }
            val options = (distractors + w.cn).shuffled()
            out.add(
                Question(
                    q = "「${w.en}」的意思是？",
                    options = options,
                    answer = options.indexOf(w.cn).coerceAtLeast(0),
                    en = w.en,
                    cn = w.cn
                )
            )
        }
        return out
    }
}
