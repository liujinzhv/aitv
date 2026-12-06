package com.aitv.launcher.growth

import android.content.ContentValues
import com.aitv.launcher.data.AppDb
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 作业助手的错题本。
 *
 * 一句话原则：只记「没写的」和「写错的」，只记错因分析，**不存正确答案**。
 * 大模型被要求在提示词层面就不给答案，这里再兜一层——即使回复里带了答案，
 * 也只取题干 / 孩子的答案 / 状态 / 分析四个字段。
 */
object HomeworkStore {

    data class Mistake(
        val id: Long = 0,
        val subject: String,
        val grade: String,
        val no: String,
        val question: String,
        val answer: String,
        val status: String,
        val analysis: String,
        val createdAt: Long = 0
    )

    private const val TABLE = "homework_mistake"

    /** 把一次分析结果写进错题本，返回写入条数 */
    fun save(subject: String, grade: String, items: List<Mistake>): Int {
        if (items.isEmpty()) return 0
        val petId = runCatching { GrowthStore.pets().firstOrNull()?.id.orEmpty() }.getOrDefault("")
        val now = System.currentTimeMillis()
        val db = AppDb.db()
        db.beginTransaction()
        var count = 0
        try {
            items.forEach { m ->
                val values = ContentValues().apply {
                    put("pet_id", petId)
                    put("subject", subject)
                    put("grade", grade)
                    put("no", m.no)
                    put("question", m.question)
                    put("answer", m.answer)
                    put("status", m.status)
                    put("analysis", m.analysis)
                    put("created_at", now)
                }
                if (db.insert(TABLE, null, values) != -1L) count++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return count
    }

    /** 最近的错题，按时间倒序 */
    fun recent(limit: Int = 60): List<Mistake> {
        val out = ArrayList<Mistake>()
        runCatching {
            AppDb.db().rawQuery(
                "SELECT id,subject,grade,no,question,answer,status,analysis,created_at FROM $TABLE " +
                    "ORDER BY created_at DESC, id DESC LIMIT $limit",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Mistake(
                            id = c.getLong(0),
                            subject = c.getString(1),
                            grade = c.getString(2),
                            no = c.getString(3),
                            question = c.getString(4),
                            answer = c.getString(5),
                            status = c.getString(6),
                            analysis = c.getString(7),
                            createdAt = c.getLong(8)
                        )
                    )
                }
            }
        }
        return out
    }

    fun count(): Int = runCatching {
        AppDb.db().rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }.getOrDefault(0)

    fun clear() {
        runCatching { AppDb.db().delete(TABLE, null, null) }
    }

    // ------------------------------------------------------------- 回复解析

    /** 大模型提示词：看作业照片，只要错题和未答，明确禁止给答案 */
    val SYSTEM_PROMPT: String = """
        你是给孩子检查作业的助手。用户发来作业照片（多张已按顺序拼接成一张），并告诉你科目和年级。
        逐题核对：先在脑子里自己算一遍 / 自己判断一遍，再和孩子写的答案比对。
        没写的题，状态记「未答」；算错、写错、抄错的题，状态记「答错」。
        对每一道这样的题，分析孩子卡在哪里、哪个概念没掌握、该复习什么。

        读题规则：题号后面的算式里，等号右边紧挨着的数字/文字就是孩子写的答案。
        例如「2. 8×3=24」表示第 2 题孩子写的是 24，answer 必须是 "24"，不算未答；
        只有等号右边什么都没有（「3. 45-18=」后面空白）才算未答，answer 才是空字符串。
        多看几眼再判断，不要把孩子写对的题当成空白。

        铁律：绝对不能说出正确答案，不能给解法、步骤、算式或最终结果，
        也不要暗示「正确答案是……」；分析只讲错因和该复习什么知识点，
        不许出现任何计算过程（例如「15 减 8 得 7」「借 1 当 10」「应为 27」）。

        只输出一个 JSON 数组，不要任何解释文字、不要代码块标记。格式：
        [{"no":"题号","question":"题干摘要，不超过40字","answer":"孩子写的答案，未答则空字符串","status":"未答或答错","analysis":"错因分析，不超过80字，不含正确答案"}]
        全部答对、没有未答时输出 []
    """.trimIndent()

    /** 第二步复核：判「答错」的题再算一遍，只留确实错的题号，避免冤枉孩子 */
    val VERIFY_PROMPT: String = """
        你是复核作业判定的助手。用户给出若干条被判为「答错」的记录，每条含题号、题干、孩子答案。
        请逐条重新计算一遍，判断是否真的答错。
        只输出真的答错的题号，JSON 数组，例如 ["2","3"]；全部其实正确就输出 []。
        不要输出任何解释，不要给正确答案。
    """.trimIndent()

    /**
     * 把模型回复解析成错题列表。
     * 模型经常在前后带「好的」「以下是」或者代码块，这里只抠第一个 [ 到最后一个 ]。
     */
    fun parse(content: String): List<Mistake> {
        val raw = content.trim()
        if (raw.isEmpty()) return emptyList()
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val json = raw.substring(start, end + 1)
        val out = ArrayList<Mistake>()
        runCatching {
            val arr = JSONTokener(json).nextValue()
            val list = when (arr) {
                is JSONArray -> arr
                is JSONObject -> arr.optJSONArray("items") ?: arr.optJSONArray("mistakes") ?: JSONArray()
                else -> JSONArray()
            }
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val question = o.optString("question").trim()
                var status = normalizeStatus(o.optString("status"), o.optString("state"))
                val answer = o.optString("answer").trim()
                if (question.isEmpty() || status.isEmpty()) continue
                // 模型有时候既读出答案又标「未答」，自相矛盾：有答案就按答错处理，交给复核筛
                if (status == "未答" && answer.isNotEmpty()) status = "答错"
                out.add(
                    Mistake(
                        subject = "",
                        grade = "",
                        no = o.optString("no").ifBlank { (i + 1).toString() },
                        question = question,
                        answer = answer,
                        status = status,
                        analysis = sanitize(o.optString("analysis").trim())
                    )
                )
            }
        }
        return out
    }

    private fun normalizeStatus(vararg raw: String): String {
        raw.forEach { s ->
            when {
                s.contains("未答") || s.contains("没写") || s.contains("空") || s.contains("blank", true) -> return "未答"
                s.contains("错") || s.contains("wrong", true) || s.contains("incorrect", true) -> return "答错"
            }
        }
        return ""
    }

    /** 解析复核结果：只剩题号，容错成 ["1","2"] 或 [1,2] */
    /** 复核回复解析成题号集合；括号都找不到时返回 null，让调用方知道「没解析出来」而不是「全部答对」 */
    fun parseWrongNos(content: String): Set<String>? {
        val out = HashSet<String>()
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        runCatching {
            val arr = JSONArray(content.substring(start, end + 1))
            for (i in 0 until arr.length()) {
                val v = arr.opt(i)
                val no = when (v) {
                    is Number -> v.toInt().toString()
                    is String -> v.trim()
                    else -> ""
                }
                if (no.isNotEmpty()) out.add(no)
            }
        }.onFailure { return null }
        return out
    }

    /**
     * 兜底：模型有时嘴上说不给答案，分析里却把算式算了一遍。
     * 按逗号/句号切碎，哪一小句同时出现数字和「算/加减乘除/得/借/进」，或者出现「答案」「应为」，就删掉它。
     * 这样「需要复习两位数减两位数的退位减法」这种点知识点的话能留下，带过程的推导会被剔掉。
     */
    private fun sanitize(text: String): String {
        if (text.isEmpty()) return text
        val banned = listOf("正确答案", "答案是", "答案应", "正确解法", "应为", "等于", "=")
        val mathWords = listOf("算", "加", "减", "乘", "除", "得", "借", "进", "结果")
        val kept = text.split("。", "；", "！", "\n", "，").filter { line ->
            val hitBanned = banned.any { line.contains(it) }
            val hasDigit = line.any { it in '0'..'9' }
            val hitMath = mathWords.any { line.contains(it) }
            !(hitBanned || (hasDigit && hitMath))
        }
        return kept.joinToString("。").trim('.', '。', ' ')
            .ifBlank { "这道题做错了，让孩子自己回看这一步的算法，再复习对应知识点。" }
    }
}
