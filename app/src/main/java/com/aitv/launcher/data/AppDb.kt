package com.aitv.launcher.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * 整个应用共用的唯一 SQLite 库：mytv.db。
 *
 * 表按业务前缀区分，避免各模块各开一个库：
 * - 媒体索引：media_index / live_channel / meta；
 * - 成长模块：growth_pet / growth_day / growth_meta。
 *
 * 老版本曾分别使用 mytv_index.db 和 mytv_growth.db，首次创建新库时会把这两份数据复制进来，
 * 然后把旧文件改名为 *.bak 留底，之后不再读写旧库。
 */
object AppDb {

    const val DB_NAME = "mytv.db"
    const val DB_VERSION = 8

    private const val LEGACY_INDEX_DB = "mytv_index.db"
    private const val LEGACY_GROWTH_DB = "mytv_growth.db"

    private class Helper(private val ctx: Context) :
        SQLiteOpenHelper(ctx.applicationContext, DB_NAME, null, DB_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            createSchema(db)
            runCatching { importLegacyIndex(ctx, db) }
            runCatching { importLegacyGrowth(ctx, db) }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // 单库版本演进：后续版本在这里按 oldVersion 逐级 ALTER，不要 DROP 业务表
            if (oldVersion < 2) {
                createScheduleTables(db)
            }
            if (oldVersion < 3) {
                createQuizTables(db)
            }
            if (oldVersion < 4) {
                // 欠缺知识点加「是否待练」开关：答对就关上，答错再打开
                addColumnIfMissing(db, "quiz_weak", "active", "INTEGER NOT NULL DEFAULT 1")
            }
            if (oldVersion < 5) {
                createFarmTables(db)
            }
            if (oldVersion < 6) {
                createWordTables(db)
            }
            if (oldVersion < 7) {
                createUsageTables(db)
            }
            if (oldVersion < 8) {
                createHomeworkTables(db)
            }
        }
    }

    @Volatile
    private var helper: Helper? = null

    fun db(): SQLiteDatabase {
        val existing = helper
        if (existing != null) return existing.writableDatabase
        synchronized(this) {
            val h = helper ?: Helper(com.aitv.launcher.App.ctx).also { helper = it }
            return h.writableDatabase
        }
    }

    private fun createSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS media_index (
                path TEXT PRIMARY KEY,
                kind TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT,
                album TEXT,
                tag_title TEXT,
                tag_artist TEXT,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                year INTEGER NOT NULL DEFAULT 0,
                season INTEGER NOT NULL DEFAULT 0,
                episode INTEGER NOT NULL DEFAULT 0,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                size INTEGER NOT NULL DEFAULT 0,
                modified INTEGER NOT NULL DEFAULT 0,
                taken_at INTEGER NOT NULL DEFAULT 0,
                poster_path TEXT,
                thumb_path TEXT,
                metadata_loaded INTEGER NOT NULL DEFAULT 0,
                missing INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_kind_missing ON media_index(kind, missing)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS live_channel (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                url TEXT NOT NULL,
                group_name TEXT NOT NULL DEFAULT '',
                logo TEXT,
                logo_path TEXT,
                logo_tries INTEGER NOT NULL DEFAULT 0,
                sort_index INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS meta (
                key TEXT PRIMARY KEY,
                value TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS growth_pet (
                id TEXT PRIMARY KEY,
                owner TEXT NOT NULL,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                chore TEXT NOT NULL,
                skin INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS growth_day (
                pet_id TEXT NOT NULL,
                date TEXT NOT NULL,
                school INTEGER NOT NULL DEFAULT 0,
                homework INTEGER NOT NULL DEFAULT 0,
                sleep INTEGER NOT NULL DEFAULT 0,
                wake INTEGER NOT NULL DEFAULT 0,
                brush INTEGER NOT NULL DEFAULT 0,
                exam INTEGER NOT NULL DEFAULT 0,
                chore INTEGER NOT NULL DEFAULT 0,
                submitted INTEGER NOT NULL DEFAULT 1,
                by_parent INTEGER NOT NULL DEFAULT 0,
                health INTEGER NOT NULL DEFAULT 100,
                xp INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (pet_id, date)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_growth_day_date ON growth_day(date)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS growth_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )
        createScheduleTables(db)
        createQuizTables(db)
        createFarmTables(db)
        createWordTables(db)
        createUsageTables(db)
        createHomeworkTables(db)
    }

    /**
     * 作业助手的错题本：一次分析出的每道未答 / 答错题记一行。
     * 只存题干、孩子的答案、状态和错因分析，不存正确答案。
     */
    private fun createHomeworkTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS homework_mistake (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pet_id TEXT NOT NULL DEFAULT '',
                subject TEXT NOT NULL DEFAULT '',
                grade TEXT NOT NULL DEFAULT '',
                no TEXT NOT NULL DEFAULT '',
                question TEXT NOT NULL DEFAULT '',
                answer TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT '',
                analysis TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_homework_created ON homework_mistake(created_at)")
    }

    /**
     * 使用记录：一条 = 一次"进入页面到离开页面"。
     * day 是开始那一刻的日期（yyyy-MM-dd），跨零点的那一段算在开始那天。
     */
    private fun createUsageTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS usage_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                day TEXT NOT NULL,
                module TEXT NOT NULL,
                start_at INTEGER NOT NULL DEFAULT 0,
                end_at INTEGER NOT NULL DEFAULT 0,
                seconds INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_usage_day ON usage_log(day, module)")
    }

    /**
     * 单词消消乐的错词本：一个孩子一个单词一行，记错了几次、对了几次，
     * 以及出错时在哪一段 / 哪个年级，供大模型按年级出题。
     */
    private fun createWordTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS word_mistake (
                pet_id TEXT NOT NULL,
                en TEXT NOT NULL,
                cn TEXT NOT NULL,
                stage TEXT NOT NULL DEFAULT '',
                grade TEXT NOT NULL DEFAULT '',
                wrong INTEGER NOT NULL DEFAULT 0,
                right INTEGER NOT NULL DEFAULT 0,
                last_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (pet_id, en)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_word_mistake_pet ON word_mistake(pet_id, wrong)")
    }

    /**
     * 知识挑战：孩子年级、每个科目欠缺的知识点、每轮答题记录。
     * 年级单独一张表，方便 6 月 30 日自动升级时只改一行。
     */    private fun createQuizTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS quiz_grade (
                pet_id TEXT PRIMARY KEY,
                grade INTEGER NOT NULL DEFAULT 0,
                anchor TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS quiz_weak (
                pet_id TEXT NOT NULL,
                subject TEXT NOT NULL,
                point TEXT NOT NULL,
                wrong INTEGER NOT NULL DEFAULT 0,
                right INTEGER NOT NULL DEFAULT 0,
                last_wrong INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                active INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (pet_id, subject, point)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS quiz_record (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pet_id TEXT NOT NULL,
                subject TEXT NOT NULL,
                grade INTEGER NOT NULL DEFAULT 0,
                total INTEGER NOT NULL DEFAULT 0,
                correct INTEGER NOT NULL DEFAULT 0,
                detail TEXT,
                created_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_quiz_record_pet ON quiz_record(pet_id, created_at)")
    }

    /**
     * 开心农场：每个宠物一块地。growth 是成长值（0-100），health 是健康度（默认 80），
     * bugs 表示有没有虫，planted_at / settled_at 用来做每天 19 点后的结算。
     */
    private fun createFarmTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS farm_plot (
                pet_id TEXT PRIMARY KEY,
                plant TEXT NOT NULL DEFAULT '',
                growth INTEGER NOT NULL DEFAULT 0,
                health INTEGER NOT NULL DEFAULT 80,
                bugs INTEGER NOT NULL DEFAULT 0,
                planted_at TEXT NOT NULL DEFAULT '',
                settled_at TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    /** 版本升级时补列：表里已经有这一列就跳过，避免重复 ALTER 报错 */    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, type: String) {
        val exists = runCatching {
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(1) == column) found = true
                found
            }
        }.getOrElse { true }
        if (!exists) db.execSQL("ALTER TABLE $table ADD COLUMN $column $type")
    }

    /** 成长模块的互动问答，v2 新增，独立成表避免动成长主表 */
    private fun createScheduleTables(db: SQLiteDatabase) {
        // 作息表存在 growth_meta 里（按宠物一条 JSON），这里只建互动问答表
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS growth_chat (
                pet_id TEXT NOT NULL,
                date TEXT NOT NULL,
                slot TEXT NOT NULL,
                answers TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (pet_id, date, slot)
            )
            """.trimIndent()
        )
    }

    private fun importLegacyIndex(ctx: Context, db: SQLiteDatabase) {
        val path = ctx.getDatabasePath(LEGACY_INDEX_DB)
        if (!path.isFile || path.length() <= 0) return
        SQLiteDatabase.openDatabase(path.absolutePath, null, SQLiteDatabase.OPEN_READONLY)?.use { src ->
            copyTable(
                src, db, "media_index",
                listOf(
                    "path", "kind", "title", "artist", "album", "tag_title", "tag_artist",
                    "duration_ms", "year", "season", "episode", "width", "height", "size",
                    "modified", "taken_at", "poster_path", "thumb_path", "metadata_loaded", "missing"
                )
            )
            copyTable(
                src, db, "live_channel",
                listOf("id", "name", "url", "group_name", "logo", "logo_path", "logo_tries", "sort_index")
            )
            copyTable(src, db, "meta", listOf("key", "value"))
        }
        backup(path)
    }

    private fun importLegacyGrowth(ctx: Context, db: SQLiteDatabase) {
        val path = ctx.getDatabasePath(LEGACY_GROWTH_DB)
        if (!path.isFile || path.length() <= 0) return
        SQLiteDatabase.openDatabase(path.absolutePath, null, SQLiteDatabase.OPEN_READONLY)?.use { src ->
            copyTable(
                src, db, "growth_pet", listOf("id", "owner", "name", "kind", "chore", "skin", "created_at", "sort_order"),
                from = "pet"
            )
            copyTable(
                src, db, "growth_day",
                listOf(
                    "pet_id", "date", "school", "homework", "sleep", "wake", "brush",
                    "exam", "chore", "submitted", "by_parent", "health", "xp"
                ),
                from = "pet_day"
            )
            copyTable(src, db, "growth_meta", listOf("key", "value"), from = "meta")
        }
        backup(path)
    }

    private fun backup(file: File) {
        // 主文件和 WAL/SHM 一起改名，避免留下半套日志
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            val src = if (suffix.isEmpty()) file else File(file.parentFile, file.name + suffix)
            if (!src.exists()) return@forEach
            val target = File(src.parentFile, src.name + ".bak")
            runCatching { if (target.exists()) target.delete() }
            src.renameTo(target)
        }
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1", arrayOf(table)).use { it.moveToFirst() }

    /** 把旧库里的表整表复制到新库，列名显式列出，缺列旧库直接跳过 */
    private fun copyTable(
        src: SQLiteDatabase,
        dst: SQLiteDatabase,
        table: String,
        columns: List<String>,
        from: String = table
    ) {
        if (!tableExists(src, from)) return
        val available = mutableListOf<String>()
        src.rawQuery("PRAGMA table_info($from)", null).use { c ->
            val names = HashSet<String>()
            while (c.moveToNext()) names.add(c.getString(c.getColumnIndexOrThrow("name")))
            columns.filterTo(available) { it in names }
        }
        if (available.isEmpty()) return
        val columnList = available.joinToString(",")
        val holders = available.joinToString(",") { "?" }
        dst.compileStatement("INSERT OR REPLACE INTO $table ($columnList) VALUES ($holders)").use { st ->
            src.rawQuery("SELECT $columnList FROM $from", null).use { c ->
                while (c.moveToNext()) {
                    st.clearBindings()
                    available.forEachIndexed { index, _ -> bindValue(st, index + 1, c, index) }
                    st.executeInsert()
                }
            }
        }
    }

    private fun bindValue(st: android.database.sqlite.SQLiteStatement, position: Int, c: Cursor, index: Int) {
        when (c.getType(index)) {
            Cursor.FIELD_TYPE_NULL -> st.bindNull(position)
            Cursor.FIELD_TYPE_INTEGER -> st.bindLong(position, c.getLong(index))
            Cursor.FIELD_TYPE_FLOAT -> st.bindDouble(position, c.getDouble(index))
            Cursor.FIELD_TYPE_BLOB -> st.bindBlob(position, c.getBlob(index))
            else -> st.bindString(position, c.getString(index) ?: "")
        }
    }
}