package com.aitv.launcher.growth

import android.content.Context
import org.json.JSONObject

/**
 * 单词库：直接用开源项目 jinronga/english-words 整理的人教版小学英语词表
 * （https://github.com/jinronga/english-words ，小学 三年级~六年级，上下册合并）。
 * 词表随包放在 assets/words_pep.json，离线可用；按年级分组，进游戏时选年级。
 */
object WordBank {

    data class Entry(val cn: String, val en: String)

    data class Grade(val name: String, val entries: List<Entry>)

    const val SOURCE = "github.com/jinronga/english-words"

    @Volatile
    private var cache: List<Grade>? = null

    private val lock = Any()

    fun grades(ctx: Context): List<Grade> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val list = runCatching { parse(ctx) }.getOrElse { emptyList() }
            cache = list
            return list
        }
    }

    /** grade 传 null 表示综合（所有年级混着抽） */
    fun entries(ctx: Context, grade: String?): List<Entry> {
        val all = grades(ctx)
        if (grade == null) return all.flatMap { it.entries }
        return all.firstOrNull { it.name == grade }?.entries.orEmpty()
    }

    private fun parse(ctx: Context): List<Grade> {
        val text = ctx.assets.open("words_pep.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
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
                if (cn.isNotEmpty() && en.isNotEmpty()) entries.add(Entry(cn, en))
            }
            if (name.isNotEmpty() && entries.isNotEmpty()) out.add(Grade(name, entries))
        }
        // 词表文件本身是倒着放的，这里按三→六排好
        val order = listOf("三年级", "四年级", "五年级", "六年级")
        return out.sortedBy { g -> order.indexOf(g.name).let { if (it < 0) order.size else it } }
    }
}
