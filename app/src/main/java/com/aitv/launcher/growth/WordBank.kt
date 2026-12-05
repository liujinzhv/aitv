package com.aitv.launcher.growth

import android.content.Context
import org.json.JSONObject

/**
 * 单词库：直接用开源项目 jinronga/english-words 整理的人教版词表
 * （https://github.com/jinronga/english-words）。
 *
 * 分四段，每段一个 assets 文件，按需加载，避免开机就把一万多词全解析一遍：
 * - 小学：人教版 PEP 三~六年级（words_pep.json）
 * - 初中：人教版 七~九年级（words_junior.json）
 * - 高中：人教版 必修 / 选修（words_senior.json）
 * - 大学：四级 / 六级（words_college.json）
 */
object WordBank {

    data class Entry(val cn: String, val en: String, val ph: String = "")

    data class Grade(val name: String, val entries: List<Entry>)

    const val SOURCE = "github.com/jinronga/english-words"

    const val STAGE_PRIMARY = "小学"
    const val STAGE_JUNIOR = "初中"
    const val STAGE_SENIOR = "高中"
    const val STAGE_COLLEGE = "大学"

    val STAGES = listOf(STAGE_PRIMARY, STAGE_JUNIOR, STAGE_SENIOR, STAGE_COLLEGE)

    private val assetOf = mapOf(
        STAGE_PRIMARY to "words_pep.json",
        STAGE_JUNIOR to "words_junior.json",
        STAGE_SENIOR to "words_senior.json",
        STAGE_COLLEGE to "words_college.json"
    )

    /** 词表文件里的年级是乱序的，按这个顺序排 */
    private val orderOf = mapOf(
        STAGE_PRIMARY to listOf("三年级", "四年级", "五年级", "六年级"),
        STAGE_JUNIOR to listOf("七年级", "八年级", "九年级"),
        STAGE_SENIOR to listOf("必修", "选修"),
        STAGE_COLLEGE to listOf("四级", "六级")
    )

    private val cache = HashMap<String, List<Grade>>()
    private val lock = Any()

    fun grades(ctx: Context, stage: String): List<Grade> {
        cache[stage]?.let { return it }
        synchronized(lock) {
            cache[stage]?.let { return it }
            val list = runCatching { parse(ctx, stage) }.getOrElse { emptyList() }
            cache[stage] = list
            return list
        }
    }

    /** grade 传 null 表示这一段所有年级混着抽 */
    fun entries(ctx: Context, stage: String, grade: String?): List<Entry> {
        val all = grades(ctx, stage)
        if (grade == null) return all.flatMap { it.entries }
        return all.firstOrNull { it.name == grade }?.entries.orEmpty()
    }

    fun total(ctx: Context, stage: String): Int = grades(ctx, stage).sumOf { g -> g.entries.size }

    /** 年级 → 学段：一~六年级算小学，七~九年级算初中，其余返回 null 交给调用方兜底 */
    fun stageOfGrade(gradeLabel: String): String? = when (gradeLabel) {
        "一年级", "二年级", "三年级", "四年级", "五年级", "六年级" -> STAGE_PRIMARY
        "七年级", "八年级", "九年级" -> STAGE_JUNIOR
        else -> null
    }

    private fun parse(ctx: Context, stage: String): List<Grade> {
        val asset = assetOf[stage] ?: return emptyList()
        val text = ctx.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(text)
        val arr = root.optJSONArray("grades") ?: return emptyList()
        val out = ArrayList<Grade>(arr.length())
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val name = g.optString("name").trim()
            val words = g.optJSONArray("words") ?: continue
            val entries = ArrayList<Entry>(words.length())
            for (j in 0 until words.length()) {
                val w = words.optJSONObject(j) ?: continue
                val cn = w.optString("cn").trim()
                val en = w.optString("en").trim()
                // 音标由上游词表的英式 / 美式音标整理而来，缺失时留空
                val ph = w.optString("ph").trim()
                if (cn.isNotEmpty() && en.isNotEmpty()) entries.add(Entry(cn, en, ph))
            }
            if (name.isNotEmpty() && entries.isNotEmpty()) out.add(Grade(name, entries))
        }
        val order = orderOf[stage].orEmpty()
        return out.sortedBy { g -> order.indexOf(g.name).let { if (it < 0) order.size else it } }
    }
}
