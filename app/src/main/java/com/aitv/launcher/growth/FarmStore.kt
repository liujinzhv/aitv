package com.aitv.launcher.growth

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 开心农场：每个孩子（宠物）一块地，种胡萝卜或大白菜。
 *
 * 规则（按家长定的来）：
 * - 植物成长值默认 0，健康度默认 80；
 * - 健康 < 80 招虫子；健康 > 80 虫子消失；
 * - 有虫每天 -5 健康，没虫每天 -1 健康；
 * - 每天 19:00 以后结算，把从种下那天到今天的、还没结算的天数一次补上；
 * - 每答完一轮知识挑战，这棵植物 +1 健康、+1 成长值；
 * - 成长值到 100 就能收获，收完必须重新选一种植物；
 * - 成长值分段：0-20 发芽期、21-40 幼苗期、41-60 成长期、61-80 结实期、81-100 成熟期。
 */
object FarmStore {

    val PLANTS = listOf("胡萝卜", "大白菜")

    const val MAX_GROWTH = 100
    const val DEFAULT_HEALTH = 80
    const val HEALTH_CAP = 100

    /** 19 点以后才算当天过完 */
    private const val SETTLE_HOUR = 19

    data class Plot(
        val petId: String,
        val plant: String,
        val growth: Int,
        val health: Int,
        val bugs: Boolean,
        val plantedAt: String,
        val settledAt: String
    ) {
        val empty: Boolean get() = plant.isBlank()
        val stage: String get() = stageOf(growth)
        val canHarvest: Boolean get() = growth >= MAX_GROWTH
    }

    fun stageOf(growth: Int): String = when {
        growth <= 20 -> "发芽期"
        growth <= 40 -> "幼苗期"
        growth <= 60 -> "成长期"
        growth <= 80 -> "结实期"
        else -> "成熟期"
    }

    /** 读一块地；顺手把该结算的天数结算掉 */
    fun plot(petId: String): Plot {
        settle(petId)
        return read(petId)
    }

    fun plant(petId: String, plant: String) {
        val today = LocalDate.now().toString()
        val values = ContentValues().apply {
            put("pet_id", petId)
            put("plant", plant)
            put("growth", 0)
            put("health", DEFAULT_HEALTH)
            put("bugs", 0)
            put("planted_at", today)
            put("settled_at", today)
            put("updated_at", System.currentTimeMillis())
        }
        db().insertWithOnConflict("farm_plot", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** 收获：只有成长值满 100 才行；收完这块地变空，等孩子重新选植物 */
    fun harvest(petId: String, plant: String): Boolean {
        settle(petId)
        val current = read(petId)
        if (current.empty || current.plant != plant || !current.canHarvest) return false
        val values = ContentValues().apply {
            put("plant", "")
            put("growth", 0)
            put("health", DEFAULT_HEALTH)
            put("bugs", 0)
            put("planted_at", "")
            put("settled_at", LocalDate.now().toString())
            put("updated_at", System.currentTimeMillis())
        }
        db().update("farm_plot", values, "pet_id = ?", arrayOf(petId))
        return true
    }

    /**
     * 每答完一轮知识挑战：这棵植物 +1 健康、+1 成长值。
     * 没种东西就不加（避免孩子答题后凭空长出一棵）。
     */
    fun quizReward(petId: String) {
        settle(petId)
        val current = read(petId)
        if (current.empty) return
        val health = (current.health + 1).coerceAtMost(HEALTH_CAP)
        val growth = (current.growth + 1).coerceAtMost(MAX_GROWTH)
        write(petId, growth, health, bugState(health, current.bugs))
    }

    /** 每天 19 点以后，把还没结算的天数一次结完（关机漏掉的也补） */
    fun settle(petId: String) {
        val current = read(petId)
        if (current.empty) return
        val today = LocalDate.now()
        val start = runCatching { LocalDate.parse(current.settledAt.ifBlank { current.plantedAt }) }.getOrNull()
            ?: today
        if (!start.isBefore(today)) return

        var health = current.health
        var bugs = current.bugs
        var settled = start
        var day = start.plusDays(1)
        while (!day.isAfter(today)) {
            // 今天的结算必须等 19 点以后
            if (day == today) {
                val now = LocalDateTime.now()
                if (now.hour < SETTLE_HOUR) break
            }
            health -= if (bugs) 5 else 1
            if (health < 0) health = 0
            bugs = bugState(health, bugs)
            settled = day
            day = day.plusDays(1)
        }
        if (settled != start) write(petId, current.growth, health, bugs, settled.toString())
    }

    /** <80 招虫，>80 虫子消失，正好 80 保持原样 */
    private fun bugState(health: Int, bugs: Boolean): Boolean = when {
        health < 80 -> true
        health > 80 -> false
        else -> bugs
    }

    private fun db(): SQLiteDatabase = GrowthDb.db()

    private fun read(petId: String): Plot {
        var plot = Plot(petId, "", 0, DEFAULT_HEALTH, false, "", "")
        db().rawQuery(
            "SELECT plant, growth, health, bugs, planted_at, settled_at FROM farm_plot WHERE pet_id = ?",
            arrayOf(petId)
        ).use { c ->
            if (c.moveToFirst()) {
                plot = Plot(
                    petId,
                    c.getString(0).orEmpty(),
                    c.getInt(1),
                    c.getInt(2),
                    c.getInt(3) != 0,
                    c.getString(4).orEmpty(),
                    c.getString(5).orEmpty()
                )
            }
        }
        return plot
    }

    private fun write(petId: String, growth: Int, health: Int, bugs: Boolean, settledAt: String? = null) {
        val values = ContentValues().apply {
            put("growth", growth.coerceIn(0, MAX_GROWTH))
            put("health", health.coerceIn(0, HEALTH_CAP))
            put("bugs", if (bugs) 1 else 0)
            put("updated_at", System.currentTimeMillis())
            if (settledAt != null) put("settled_at", settledAt)
        }
        val exists = runCatching {
            db().rawQuery("SELECT 1 FROM farm_plot WHERE pet_id = ?", arrayOf(petId)).use { it.moveToFirst() }
        }.getOrElse { false }
        if (exists) {
            db().update("farm_plot", values, "pet_id = ?", arrayOf(petId))
        } else {
            values.put("pet_id", petId)
            values.put("plant", "")
            db().insertWithOnConflict("farm_plot", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** 成长故事里的一行农场概况 */
    fun summary(petId: String): String {
        val plot = plot(petId)
        if (plot.empty) return "农场：还没种东西，去开心农场选个种子"
        return buildString {
            append("农场：${plot.plant} · ${plot.stage} · 成长 ${plot.growth}/$MAX_GROWTH · 健康 ${plot.health}")
            append(if (plot.bugs) " · 有虫（每天 -5）" else " · 无虫（每天 -1）")
            if (plot.canHarvest) append(" · 可以收获了")
        }
    }

    /** 删除宠物时一起清掉它的地块 */
    fun purge(petId: String) {
        runCatching { db().delete("farm_plot", "pet_id = ?", arrayOf(petId)) }
    }

    /** 清理已经没有宠物的孤儿地块（宠物被删、或数据残留） */
    fun purgeOrphans() {
        runCatching {
            val alive = GrowthStore.pets().map { it.id }
            if (alive.isEmpty()) db().delete("farm_plot", null, null)
            else db().delete("farm_plot", "pet_id NOT IN (" + alive.joinToString(",") { "?" } + ")", alive.toTypedArray())
        }
    }

    /** 应用启动或打开页面时，把所有地块都结算一遍 */
    fun settleAll() {
        GrowthStore.pets().forEach { pet ->
            runCatching { settle(pet.id) }
        }
    }
}
