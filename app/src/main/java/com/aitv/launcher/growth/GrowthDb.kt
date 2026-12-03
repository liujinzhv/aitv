package com.aitv.launcher.growth

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.aitv.launcher.data.AppDb

/**
 * 成长模块的表访问入口，实际库是全应用共用的 [AppDb]（mytv.db）。
 *
 * 表结构：
 * - growth_pet：一只宠物一行，存主人、名字、类型、缺粮任务、当前皮肤；
 * - growth_day：一只宠物一天一行，存当天勾选情况和结算后的健康度 / 成长值；
 * - growth_meta：学期开始日、宠物序号、是否已从旧版 growth.json 迁移等零散配置。
 *
 * 旧版本的 growth.json 会在首次打开时整库导入一次，随后改名为 growth.json.bak 留底。
 */
object GrowthDb {

    const val TABLE_PET = "growth_pet"
    const val TABLE_DAY = "growth_day"
    const val TABLE_META = "growth_meta"
    const val TABLE_CHAT = "growth_chat"

    fun db(): SQLiteDatabase = AppDb.db()

    fun readMeta(key: String): String? =
        db().rawQuery("SELECT value FROM $TABLE_META WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun writeMeta(key: String, value: String) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        db().insertWithOnConflict(TABLE_META, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }
}