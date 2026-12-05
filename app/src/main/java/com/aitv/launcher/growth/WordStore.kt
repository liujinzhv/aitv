package com.aitv.launcher.growth

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/**
 * 单词错题本：按孩子（宠物）记录单词消消乐里配错过的单词。
 *
 * 表 word_mistake 一行 = 一个孩子 + 一个单词：
 * - wrong / right：配错、答对次数，用来排序（错得多的先复习）；
 * - stage / grade：出错时所在的学段和年级，大模型出题时会带上；
 * - last_at：最后一次出错时间，做二级排序。
 */
object WordStore {

    data class Mistake(
        val en: String,
        val cn: String,
        val stage: String,
        val grade: String,
        val wrong: Int,
        val right: Int,
        val lastAt: Long
    )

    const val TABLE = "word_mistake"

    /** 当前孩子：成长模块里第一只宠物；没有宠物时不记录，不影响玩 */
    fun currentPet(): String? = runCatching {
        QuizStore.childrenOrPets().firstOrNull()?.petId
    }.getOrNull()

    fun record(petId: String?, stage: String, grade: String, entry: WordBank.Entry, correct: Boolean) {
        if (petId.isNullOrBlank()) return
        val db = GrowthDb.db()
        val now = System.currentTimeMillis()
        // minSdk 26 的 SQLite 没有 UPSERT，先探一下有没有，再更新 / 插入
        runCatching {
            val exists = db.rawQuery(
                "SELECT 1 FROM $TABLE WHERE pet_id = ? AND en = ? LIMIT 1",
                arrayOf(petId, entry.en)
            ).use { it.moveToFirst() }
            if (exists) {
                // 答对一次就把错误次数减一，减到 0 就不再出现在错词本里
                val counterSql = if (correct) {
                    "wrong = CASE WHEN wrong > 0 THEN wrong - 1 ELSE 0 END, right = right + 1"
                } else {
                    "wrong = wrong + 1"
                }
                db.execSQL(
                    "UPDATE $TABLE SET cn = ?, stage = ?, grade = ?, last_at = ?, $counterSql " +
                        " WHERE pet_id = ? AND en = ?",
                    arrayOf(entry.cn, stage, grade, now, petId, entry.en)
                )
            } else {
                val values = ContentValues().apply {
                    put("pet_id", petId)
                    put("en", entry.en)
                    put("cn", entry.cn)
                    put("stage", stage)
                    put("grade", grade)
                    put("wrong", if (correct) 0 else 1)
                    put("right", if (correct) 1 else 0)
                    put("last_at", now)
                }
                db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }.onFailure { com.aitv.launcher.App.log("记录错词失败：${it.message}") }
    }

    fun mistakes(petId: String?, limit: Int = 30, stage: String? = null): List<Mistake> {
        if (petId.isNullOrBlank()) return emptyList()
        val where = StringBuilder("pet_id = ?")
        val args = arrayListOf(petId)
        if (!stage.isNullOrBlank()) {
            where.append(" AND stage = ?")
            args.add(stage)
        }
        val out = ArrayList<Mistake>()
        runCatching {
            GrowthDb.db().rawQuery(
                "SELECT en, cn, stage, grade, wrong, right, last_at FROM $TABLE " +
                    "WHERE $where AND wrong > 0 ORDER BY wrong DESC, last_at DESC LIMIT $limit",
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Mistake(
                            en = c.getString(0),
                            cn = c.getString(1),
                            stage = c.getString(2).orEmpty(),
                            grade = c.getString(3).orEmpty(),
                            wrong = c.getInt(4),
                            right = c.getInt(5),
                            lastAt = c.getLong(6)
                        )
                    )
                }
            }
        }.onFailure { com.aitv.launcher.App.log("读错词失败：${it.message}") }
        return out
    }

    fun count(petId: String?): Int {
        if (petId.isNullOrBlank()) return 0
        return runCatching {
            GrowthDb.db().rawQuery(
                "SELECT COUNT(*) FROM $TABLE WHERE pet_id = ? AND wrong > 0", arrayOf(petId)
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    fun clear(petId: String?) {
        if (petId.isNullOrBlank()) return
        runCatching {
            GrowthDb.db().delete(TABLE, "pet_id = ?", arrayOf(petId))
        }
    }

    /** 删掉宠物时一起清掉它的单词记录 */
    fun purge(petId: String) {
        if (petId.isBlank()) return
        runCatching { GrowthDb.db().delete(TABLE, "pet_id = ?", arrayOf(petId)) }
    }
}
