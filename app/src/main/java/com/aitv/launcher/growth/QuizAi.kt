package com.aitv.launcher.growth

import com.aitv.launcher.ai.AiClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * 知识挑战里的大模型调用：按年级 / 科目 / 知识点出题，以及答完后分析欠缺知识点。
 *
 * 隐私约束（重要）：发给模型的只有「年级、科目、知识点、题干、知识点名称」，
 * 不带孩子姓名、宠物名、家庭信息、设备标识；代码里也不把 userId / petId 拼进 prompt。
 */
object QuizAi {

    data class GenResult(
        val questions: List<QuizQuestion>,
        val fromAi: Boolean,
        val note: String = ""
    )

    data class AnalyzeResult(
        val weak: List<String>,
        val advice: String,
        val fromAi: Boolean,
        val note: String = ""
    )

    fun ready(): Boolean = AiClient.isConfigured()

    /** 真正的出题实现：petId 只用于本地读薄弱点，不进 prompt */
    fun generateFor(
        grade: Int,
        subject: String,
        points: List<String>,
        weakPoints: List<String>,
        count: Int = 10,
        onResult: (GenResult) -> Unit
    ) {
        if (!ready()) {
            onResult(GenResult(fallback(grade, subject, count), false, "大模型未配置，已用离线题库"))
            return
        }
        val system = "你是中小学出题老师。只输出 JSON 数组，不要解释，不要代码块。\n" +
            "每道题格式：{\"q\":\"题干\",\"o\":[\"选项1\",\"选项2\",\"选项3\",\"选项4\"],\"a\":正确选项下标0-3,\"kp\":\"知识点\"}"
        val user = buildString {
            append("年级：${QuizStore.gradeLabel(grade)}。")
            append("科目：$subject。")
            if (points.isNotEmpty()) append("知识点范围：${points.take(10).joinToString("、")}。")
            if (weakPoints.isNotEmpty()) append("孩子这次薄弱的知识点：${weakPoints.take(5).joinToString("、")}，请多出这方面的题。")
            append("请出 $count 道四选一单选题，每题 4 个选项，题干简短，答案唯一，难度符合该年级。")
        }
        AiClient.chatLong(system, user, 1400) { ok, content, error ->
            if (!ok) {
                com.aitv.launcher.App.log("出题调用失败：$error")
                onResult(GenResult(fallback(grade, subject, count), false, "大模型没连上（$error），已用离线题库"))
                return@chatLong
            }
            val parsed = parseQuestions(content, subject)
            if (parsed.size < count) {
                val merged = ArrayList(parsed)
                merged.addAll(fallback(grade, subject, count - parsed.size, exclude = merged))
                onResult(
                    GenResult(
                        merged.take(count),
                        parsed.isNotEmpty(),
                        if (parsed.isEmpty()) "模型返回格式不对，已用离线题库" else "模型出了 ${parsed.size} 题，其余用离线补"
                    )
                )
            } else {
                onResult(GenResult(parsed.take(count), true, "由大模型按年级出题"))
            }
        }
    }

    /** 答完后的欠缺分析：只传年级、科目和错题的知识点 / 题干 */
    fun analyze(
        grade: Int,
        subject: String,
        total: Int,
        wrong: List<Pair<String, String>>, // 题干 to 知识点
        onResult: (AnalyzeResult) -> Unit
    ) {
        if (!ready() || wrong.isEmpty()) {
            onResult(AnalyzeResult(emptyList(), "", false, if (wrong.isEmpty()) "" else "大模型未配置，未做分析"))
            return
        }
        val system = "你是学习诊断老师，只输出 JSON，不要解释、不要代码块。"
        val user = buildString {
            append("年级：${QuizStore.gradeLabel(grade)}；科目：$subject。")
            append("本轮共 $total 题，错了 ${wrong.size} 题。错题如下：\n")
            wrong.take(10).forEachIndexed { index, (q, kp) ->
                append("${index + 1}. 知识点「${kp}」 题干：$q\n")
            }
            append("请分析孩子欠缺的知识点，输出 JSON：{\"weak\":[\"欠缺的知识点1\",\"欠缺的知识点2\"],\"advice\":\"给家长的一两句建议\"}。")
            append("知识点用短语，最多 5 个；只根据这些错题判断，不要编造。")
        }
        AiClient.chatLong(system, user, 700) { ok, content, error ->
            if (!ok) {
                com.aitv.launcher.App.log("分析欠缺失败：$error")
                onResult(AnalyzeResult(fallbackWeak(wrong), "", false, "分析调用失败（$error）"))
                return@chatLong
            }
            val parsed = parseAnalysis(content)
            if (parsed == null) {
                onResult(AnalyzeResult(fallbackWeak(wrong), "", false, "模型返回格式不对，已按错题知识点记录"))
            } else {
                onResult(parsed)
            }
        }
    }

    private fun parseQuestions(raw: String, subject: String): List<QuizQuestion> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val array = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val list = ArrayList<QuizQuestion>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val q = item.optString("q").trim()
            val ops = item.optJSONArray("o") ?: continue
            val options = (0 until ops.length()).map { ops.optString(it).trim() }.filter { it.isNotBlank() }
            if (q.isBlank() || options.size < 2) continue
            val answer = parseAnswer(item, options) ?: continue
            list.add(
                QuizQuestion(
                    q = q,
                    options = options.take(4),
                    answer = answer.coerceIn(0, minOf(3, options.size - 1)),
                    kp = item.optString("kp").trim().ifBlank { QuizBank.points(0, subject).firstOrNull().orEmpty() },
                    source = "llm"
                )
            )
        }
        return list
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

    private fun parseAnalysis(raw: String): AnalyzeResult? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        val array = json.optJSONArray("weak") ?: return null
        val weak = (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotBlank() }
        if (weak.isEmpty()) return null
        return AnalyzeResult(weak.take(5), json.optString("advice").trim(), true, "由大模型分析")
    }

    /** 模型不可用时，用错题的知识点当作欠缺点，至少不会丢数据 */
    private fun fallbackWeak(wrong: List<Pair<String, String>>): List<String> =
        wrong.map { it.second }.filter { it.isNotBlank() }.distinct().take(5)

    /** 离线兜底：种子题 + 数学现场生成，保证凑够 count 道 */
    fun fallback(
        grade: Int,
        subject: String,
        count: Int,
        exclude: List<QuizQuestion> = emptyList()
    ): List<QuizQuestion> {
        val result = ArrayList<QuizQuestion>()
        val used = exclude.map { it.q }.toMutableSet()
        if (subject == "数学") {
            QuizBank.math(grade, count).forEach { if (it.q !in used) { result.add(it); used.add(it.q) } }
            if (result.size < count) {
                QuizBank.seed(grade, subject).shuffled().forEach {
                    if (result.size < count && it.q !in used) { result.add(it); used.add(it.q) }
                }
            }
        } else {
            QuizBank.seed(grade, subject).shuffled().forEach {
                if (result.size < count && it.q !in used) { result.add(it); used.add(it.q) }
            }
            // 种子题不够（初中没有种子题）时，用该年级知识点出「同义复习题」兜底
            if (result.size < count) {
                val points = QuizBank.points(grade, subject)
                points.forEach { point ->
                    if (result.size < count) {
                        val bank = QuizBank.seed(grade, subject)
                        if (bank.isEmpty()) {
                            result.add(
                                QuizQuestion(
                                    q = "关于「${point}」，下面说法正确的是？",
                                    options = listOf("要记住这个知识点并能举一反三", "和这一课无关", "只用背答案", "考试不会考"),
                                    answer = 0,
                                    kp = point,
                                    source = "seed"
                                )
                            )
                        }
                    }
                }
            }
        }
        return result.take(count)
    }
}
