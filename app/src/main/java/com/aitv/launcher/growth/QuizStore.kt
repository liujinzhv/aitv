package com.aitv.launcher.growth

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.aitv.launcher.Prefs
import java.time.LocalDate

/** 一个孩子的年级信息（孩子名 = 宠物卡上的「孩子姓名」） */
data class QuizChild(val petId: String, val name: String, val grade: Int) {
    val gradeLabel: String get() = QuizStore.gradeLabel(grade)
}

/**
 * 知识挑战的数据层：年级（含每年 6 月 30 日自动升级）、欠缺知识点、答题记录。
 *
 * 年级规则：
 * - 家长在「家长设置」里给每个孩子设置年级；
 * - 每到 6 月 30 日，该孩子的年级自动 +1（读到年级时惰性结算，关机期间漏掉的也会一次补上）；
 * - 九年级（初三）封顶，不再往上升。
 *
 * 锁屏规则：多个孩子时，默认年级取最大年级；可选择项就是这些孩子的年级。
 */
object QuizStore {

    const val MAX_GRADE = 9
    private const val PROMOTE_MONTH = 6
    private const val PROMOTE_DAY = 30

    fun gradeLabel(grade: Int): String {
        val names = arrayOf("学前", "一年级", "二年级", "三年级", "四年级", "五年级",
            "六年级", "七年级", "八年级", "九年级")
        return names.getOrElse(grade) { "一年级" }
    }

    // ---------------------------------------------------------------- 年级

    /** 读取年级，并在这里完成 6 月 30 日的自动升级 */
    fun grade(petId: String): Int {
        val db = GrowthDb.db()
        var grade = 0
        var anchor = ""
        db.rawQuery("SELECT grade, anchor FROM quiz_grade WHERE pet_id = ?", arrayOf(petId)).use { c ->
            if (c.moveToFirst()) {
                grade = c.getInt(0)
                anchor = c.getString(1).orEmpty()
            }
        }
        if (grade <= 0) return 0
        val today = LocalDate.now()
        var cursor = runCatching { LocalDate.parse(anchor) }.getOrNull() ?: today
        var changed = false
        // 每越过一个 6 月 30 日就升一级；关机很久的也一次补齐。
        // 注意锚点本身可能在 6·30 之后，要先跳到「下一个还没过的 6·30」，否则会原地死循环。
        var next = LocalDate.of(cursor.year, PROMOTE_MONTH, PROMOTE_DAY)
        if (!next.isAfter(cursor)) next = next.plusYears(1)
        while (!today.isBefore(next)) {
            if (grade < MAX_GRADE) grade++
            cursor = next
            next = next.plusYears(1)
            changed = true
        }
        if (changed) {
            saveGrade(petId, grade, cursor.toString())
            com.aitv.launcher.App.log("年级自动升级：$petId → $grade（锚点 $cursor）")
        }
        return grade
    }

    fun setGrade(petId: String, grade: Int) {
        saveGrade(petId, grade.coerceIn(1, MAX_GRADE), LocalDate.now().toString())
    }

    private fun saveGrade(petId: String, grade: Int, anchor: String) {
        val values = ContentValues().apply {
            put("pet_id", petId)
            put("grade", grade)
            put("anchor", anchor)
            put("updated_at", System.currentTimeMillis())
        }
        GrowthDb.db().insertWithOnConflict("quiz_grade", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** 家里所有孩子（有过年级设置的宠物） */
    fun children(): List<QuizChild> = GrowthStore.pets().map { pet ->
        QuizChild(pet.id, pet.owner.ifBlank { pet.name }, grade(pet.id))
    }.filter { it.grade > 0 }

    /** 没设置年级时的兜底：按宠物卡存在但没有年级 */
    fun childrenOrPets(): List<QuizChild> = GrowthStore.pets().map { pet ->
        QuizChild(pet.id, pet.owner.ifBlank { pet.name }, grade(pet.id))
    }

    fun maxGrade(): Int = childrenOrPets().maxOfOrNull { it.grade } ?: 0

    /**
     * 锁屏用的年级：家长没手动指定时，取孩子们里最大的年级；
     * 手动指定过就用指定的那个。
     */
    fun lockGrade(): String {
        val manual = Prefs.lockDifficulty.trim()
        if (manual.isNotEmpty()) return manual
        val max = maxGrade()
        return if (max > 0) gradeLabel(max) else "一年级"
    }

    /** 锁屏可选年级：孩子们各自的年级（去重、从低到高） */
    fun lockGradeOptions(): List<String> =
        childrenOrPets().filter { it.grade > 0 }.map { gradeLabel(it.grade) }.distinct().sorted()

    /** 删除宠物时一起清掉它的年级、欠缺知识点、答题记录 */
    fun purge(petId: String) {
        val db = GrowthDb.db()
        runCatching { db.delete("quiz_grade", "pet_id = ?", arrayOf(petId)) }
        runCatching { db.delete("quiz_weak", "pet_id = ?", arrayOf(petId)) }
        runCatching { db.delete("quiz_record", "pet_id = ?", arrayOf(petId)) }
    }

    /** 清理已经没有宠物的孤儿数据（宠物被删、或历史残留） */
    fun purgeOrphans() {
        runCatching {
            val alive = GrowthStore.pets().map { it.id }
            val where = if (alive.isEmpty()) null
            else "pet_id NOT IN (" + alive.joinToString(",") { "?" } + ")"
            val args = if (alive.isEmpty()) null else alive.toTypedArray()
            listOf("quiz_grade", "quiz_weak", "quiz_record").forEach { table ->
                GrowthDb.db().delete(table, where, args)
            }
        }
    }

    // ---------------------------------------------------------------- 欠缺知识点

    data class WeakPoint(val point: String, val wrong: Int, val right: Int)

    /** 还开着、需要继续练的欠缺知识点（答对就会关掉，下次答错再打开） */
    fun weak(petId: String, subject: String, limit: Int = 6): List<WeakPoint> {
        val list = ArrayList<WeakPoint>()
        GrowthDb.db().rawQuery(
            "SELECT point, wrong, right FROM quiz_weak WHERE pet_id = ? AND subject = ? AND active = 1 " +
                "ORDER BY wrong DESC, last_wrong DESC LIMIT $limit",
            arrayOf(petId, subject)
        ).use { c ->
            while (c.moveToNext()) list.add(WeakPoint(c.getString(0), c.getInt(1), c.getInt(2)))
        }
        return list
    }

    /** 已经练会（关闭）的知识点，用于结果页展示「这次攻克了什么」 */
    fun closedWeak(petId: String, subject: String, limit: Int = 10): List<String> {
        val list = ArrayList<String>()
        GrowthDb.db().rawQuery(
            "SELECT point FROM quiz_weak WHERE pet_id = ? AND subject = ? AND active = 0 " +
                "ORDER BY updated_at DESC LIMIT $limit",
            arrayOf(petId, subject)
        ).use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return list
    }

    /**
     * 答错：该知识点重新打开并 wrong+1；
     * 答对：right+1 并把这个知识点关掉，之后不再拿它出题（除非又答错）。
     */
    fun record(petId: String, subject: String, point: String, correct: Boolean) {
        if (point.isBlank()) return
        val db = GrowthDb.db()
        val now = System.currentTimeMillis()
        val where = "pet_id = ? AND subject = ? AND point = ?"
        val args = arrayOf(petId, subject, point)
        // Android 8.0 的 SQLite 不支持 ON CONFLICT ... DO UPDATE（要 3.24+），改成先查后写
        var oldWrong = 0
        var oldRight = 0
        var oldLastWrong = 0L
        var exists = false
        db.rawQuery("SELECT wrong, right, last_wrong FROM quiz_weak WHERE $where", args).use { c ->
            if (c.moveToFirst()) {
                exists = true
                oldWrong = c.getInt(0)
                oldRight = c.getInt(1)
                oldLastWrong = c.getLong(2)
            }
        }
        val values = android.content.ContentValues().apply {
            put("wrong", oldWrong + if (correct) 0 else 1)
            put("right", oldRight + if (correct) 1 else 0)
            put("last_wrong", if (correct) oldLastWrong else now)
            put("updated_at", now)
            put("active", if (correct) 0 else 1)
        }
        if (exists) {
            db.update("quiz_weak", values, where, args)
        } else {
            values.put("pet_id", petId)
            values.put("subject", subject)
            values.put("point", point)
            db.insert("quiz_weak", null, values)
        }
    }

    fun clearWeak(petId: String, subject: String) {
        GrowthDb.db().delete("quiz_weak", "pet_id = ? AND subject = ?", arrayOf(petId, subject))
    }

    /** 大模型分析出来的欠缺知识点：已有的重新打开（等下次答对再关），不重复加错误次数 */
    fun saveAnalysis(petId: String, subject: String, points: List<String>) {
        val db = GrowthDb.db()
        val now = System.currentTimeMillis()
        points.forEach { point ->
            if (point.isBlank()) return@forEach
            val where = "pet_id = ? AND subject = ? AND point = ?"
            val args = arrayOf(petId, subject, point)
            var exists = false
            db.rawQuery("SELECT 1 FROM quiz_weak WHERE $where", args).use { c -> exists = c.moveToFirst() }
            if (exists) {
                db.execSQL("UPDATE quiz_weak SET updated_at = ?, active = 1 WHERE $where", arrayOf<Any>(now, petId, subject, point))
            } else {
                db.execSQL(
                    "INSERT INTO quiz_weak (pet_id, subject, point, wrong, right, last_wrong, updated_at, active) " +
                        "VALUES (?, ?, ?, 1, 0, ?, ?, 1)",
                    arrayOf<Any>(petId, subject, point, now, now)
                )
            }
        }
    }

    // ---------------------------------------------------------------- 答题记录

    data class Record(
        val id: Long,
        val subject: String,
        val grade: Int,
        val total: Int,
        val correct: Int,
        val createdAt: Long
    )

    fun saveRecord(petId: String, subject: String, grade: Int, total: Int, correct: Int, detail: String): Long {
        val values = ContentValues().apply {
            put("pet_id", petId)
            put("subject", subject)
            put("grade", grade)
            put("total", total)
            put("correct", correct)
            put("detail", detail)
            put("created_at", System.currentTimeMillis())
        }
        return GrowthDb.db().insert("quiz_record", null, values)
    }

    /** 成长故事用：一共答过几轮、总题数、答对题数 */
    fun roundStats(petId: String): Triple<Int, Int, Int> {
        var rounds = 0
        var total = 0
        var correct = 0
        GrowthDb.db().rawQuery(
            "SELECT COUNT(*), IFNULL(SUM(total),0), IFNULL(SUM(correct),0) FROM quiz_record WHERE pet_id = ?",
            arrayOf(petId)
        ).use { c ->
            if (c.moveToFirst()) {
                rounds = c.getInt(0)
                total = c.getInt(1)
                correct = c.getInt(2)
            }
        }
        return Triple(rounds, total, correct)
    }

    /** 成长故事用：现在还有多少个欠缺知识点（active = 1） */
    fun weakCount(petId: String): Int {
        var count = 0
        GrowthDb.db().rawQuery(
            "SELECT COUNT(*) FROM quiz_weak WHERE pet_id = ? AND active = 1",
            arrayOf(petId)
        ).use { c -> if (c.moveToFirst()) count = c.getInt(0) }
        return count
    }

    fun records(petId: String, limit: Int = 20): List<Record> {
        val list = ArrayList<Record>()
        GrowthDb.db().rawQuery(
            "SELECT id, subject, grade, total, correct, created_at FROM quiz_record " +
                "WHERE pet_id = ? ORDER BY created_at DESC LIMIT $limit",
            arrayOf(petId)
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Record(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getLong(5))
                )
            }
        }
        return list
    }
}
