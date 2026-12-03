package com.aitv.launcher.growth

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.aitv.launcher.App
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** 宠物类型：小猫 / 小狗 / 小兔 */
enum class PetKind(val key: String, val label: String) {
    CAT("cat", "小猫"),
    DOG("dog", "小狗"),
    RABBIT("rabbit", "小兔");

    companion object {
        fun of(key: String): PetKind = values().firstOrNull { it.key == key } ?: CAT
    }
}

/** 每种宠物的皮肤名，第一套默认拥有，考试考得好逐套解锁 */
object Skins {
    private val names = mapOf(
        PetKind.CAT to arrayOf("橘猫", "灰云猫", "巧克力猫", "星月猫"),
        PetKind.DOG to arrayOf("柴犬", "巧克力犬", "奶油犬", "雪原犬"),
        PetKind.RABBIT to arrayOf("奶白兔", "灰豆兔", "紫梦兔", "樱花兔")
    )

    fun names(kind: PetKind): Array<String> = names[kind] ?: names[PetKind.CAT]!!
    fun name(kind: PetKind, index: Int): String {
        val list = names(kind)
        return list[index.coerceIn(0, list.size - 1)]
    }
}

/** 一天的成长记录：只有提交过的日子才会落库 */
class DayRecord(var date: String) {
    var school = false
    var homework = false
    var sleep = false
    var wake = false
    var brush = false
    var examGood = false
    var choreDone = false
    var submitted = false
    var byParent = false
    var health = 100
    var xp = 0

    /** 当天有没有食物：按时上学，或者帮爸妈做事换了买粮钱 */
    val hasFood: Boolean get() = school || choreDone

    fun copy(): DayRecord = DayRecord(date).also {
        it.school = school; it.homework = homework; it.sleep = sleep; it.wake = wake
        it.brush = brush; it.examGood = examGood; it.choreDone = choreDone
        it.submitted = submitted; it.byParent = byParent; it.health = health; it.xp = xp
    }

    fun toValues(petId: String): ContentValues = ContentValues().apply {
        put("pet_id", petId)
        put("date", date)
        put("school", if (school) 1 else 0)
        put("homework", if (homework) 1 else 0)
        put("sleep", if (sleep) 1 else 0)
        put("wake", if (wake) 1 else 0)
        put("brush", if (brush) 1 else 0)
        put("exam", if (examGood) 1 else 0)
        put("chore", if (choreDone) 1 else 0)
        put("submitted", if (submitted) 1 else 0)
        put("by_parent", if (byParent) 1 else 0)
        put("health", health)
        put("xp", xp)
    }

    companion object {
        fun fromJson(o: JSONObject): DayRecord = DayRecord(o.optString("date")).also {
            it.school = o.optBoolean("school")
            it.homework = o.optBoolean("homework")
            it.sleep = o.optBoolean("sleep")
            it.wake = o.optBoolean("wake")
            it.brush = o.optBoolean("brush")
            it.examGood = o.optBoolean("exam")
            it.choreDone = o.optBoolean("chore")
            it.submitted = o.optBoolean("submitted", true)
            it.byParent = o.optBoolean("byParent")
            it.health = o.optInt("health", 100)
            it.xp = o.optInt("xp", 0)
        }
    }
}

/** 一个孩子领养的一只宠物 */
class Pet(
    val id: String,
    var owner: String,
    var name: String,
    var kind: String,
    var chore: String,
    var skin: Int,
    var createdAt: Long
) {
    val days = sortedMapOf<String, DayRecord>()

    val petKind: PetKind get() = PetKind.of(kind)

    val sortedDays: List<DayRecord> get() = days.values.toList()

    val lastDay: DayRecord? get() = days.values.lastOrNull()

    val health: Int get() = lastDay?.health ?: 100

    val totalXp: Int get() = lastDay?.xp ?: 0

    val examGoodCount: Int get() = days.values.count { it.examGood }

    val unlockedSkins: Int get() = (1 + examGoodCount).coerceAtMost(4)

    val skinIndex: Int get() = skin.coerceIn(0, unlockedSkins - 1)

    fun today(): DayRecord? = days[LocalDate.now().toString()]

    /** 宠物生病：今天没粮又没补救，或最近连续三天健康度低于 80 */
    val sick: Boolean
        get() {
            val today = today()
            if (today != null && !today.hasFood) return true
            val last3 = days.values.toList().takeLast(3)
            if (last3.size < 3) return false
            for (i in 1 until last3.size) {
                val prev = runCatching { LocalDate.parse(last3[i - 1].date) }.getOrNull() ?: return false
                val cur = runCatching { LocalDate.parse(last3[i].date) }.getOrNull() ?: return false
                if (ChronoUnit.DAYS.between(prev, cur) != 1L) return false
            }
            return last3.all { it.health < 80 }
        }

    val level: Int get() = 1 + totalXp / XP_PER_LEVEL

    val levelProgress: Float get() = (totalXp % XP_PER_LEVEL) / XP_PER_LEVEL.toFloat()

    val stage: String
        get() = when {
            totalXp < 60 -> "幼崽"
            totalXp < 180 -> "小可爱"
            totalXp < 360 -> "活力少年"
            else -> "闪耀明星"
        }

    fun toValues(sortOrder: Int): ContentValues = ContentValues().apply {
        put("id", id)
        put("owner", owner)
        put("name", name)
        put("kind", kind)
        put("chore", chore)
        put("skin", skin)
        put("created_at", createdAt)
        put("sort_order", sortOrder)
    }

    companion object {
        const val XP_PER_LEVEL = 60

        fun fromJson(o: JSONObject): Pet = Pet(
            o.optString("id"),
            o.optString("owner"),
            o.optString("name"),
            o.optString("kind", "cat"),
            o.optString("chore"),
            o.optInt("skin", 0),
            o.optLong("createdAt", 0L)
        ).also { pet ->
            val days = o.optJSONObject("days") ?: JSONObject()
            days.keys().forEach { key ->
                runCatching { DayRecord.fromJson(days.getJSONObject(key)) }
                    .getOrNull()?.let { pet.days[it.date] = it }
            }
        }
    }
}

data class PetStats(
    val recordedDays: Int,
    val schoolDays: Int,
    val homeworkDays: Int,
    val avgHealth: Int,
    val xp: Int,
    val examGood: Int,
    val skins: Int
)

data class WeekPetStat(
    val petId: String,
    val name: String,
    val owner: String,
    val submitted: Int,
    val school: Int,
    val homework: Int,
    val avgHealth: Int,
    val xpGain: Int,
    val examGood: Int
)

data class WeekStat(
    val index: Int,
    val start: LocalDate,
    val end: LocalDate,
    val pets: List<WeekPetStat>
)

/** 宠物之间的问候题目 */
data class GreetingTopic(val label: String, val question: String, val yes: String, val no: String)

object GrowthStore {

    private const val SCENE_PLACE = "scene_place"

    private val GREETINGS = listOf(
        GreetingTopic("作业", "你的主人今天作业做完了没？", "做完啦", "还没做完呢"),
        GreetingTopic("上学", "你的主人今天按时上学了没？", "按时到校啦", "还没按时到校"),
        GreetingTopic("睡觉", "你的主人昨天按时睡觉了没？", "按时睡啦", "睡得有点晚"),
        GreetingTopic("起床", "你的主人今天按时起床了没？", "早早就起床了", "还在赖床呢"),
        GreetingTopic("刷牙", "你的主人今天刷牙了没？", "刷得香香的", "还没刷呢")
    )

    private val lock = Any()
    private var loaded = false
    private var semester = ""
    /** 学期结束日（yyyy-MM-dd）；空表示学期进行中 */
    private var termEnd = ""
    /** term=上课中，summer=暑假，winter=寒假 */
    private var termState = "term"
    private val pets = mutableListOf<Pet>()
    private var petSeq = 1
    private val schedules = HashMap<String, PetSchedule>()

    private fun legacyFile(): File = File(App.ctx.filesDir, "growth.json")

    fun todayKey(): String = LocalDate.now().toString()

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        semester = defaultSemesterStart().toString()
        migrateLegacyJson()
        loadFromDb()
    }

    /** 旧版 growth.json 只导入一次，导入后改名留底，之后所有读写都走 SQLite */
    private fun migrateLegacyJson() {
        if (GrowthDb.readMeta("imported_json") == "1") return
        val f = legacyFile()
        if (!f.isFile || f.length() <= 0) {
            GrowthDb.writeMeta("imported_json", "1")
            return
        }
        runCatching {
            val root = JSONObject(f.readText())
            val oldSemester = root.optString("semester", semester)
            val oldSeq = root.optInt("petSeq", 1)
            val array = root.optJSONArray("pets") ?: JSONArray()
            val list = ArrayList<Pet>()
            for (i in 0 until array.length()) {
                runCatching { Pet.fromJson(array.getJSONObject(i)) }.getOrNull()?.let { list.add(it) }
            }
            val db = GrowthDb.db()
            db.beginTransaction()
            try {
                list.forEachIndexed { index, pet ->
                    insertPet(db, pet, index)
                    insertDays(db, pet)
                }
                putMeta(db, "semester", oldSemester)
                putMeta(db, "pet_seq", oldSeq.toString())
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            GrowthDb.writeMeta("imported_json", "1")
            f.renameTo(File(f.parentFile, "growth.json.bak"))
        }.onFailure {
            // 旧文件解析失败就当作全新安装，绝不阻塞进入成长页
        }
    }

    private fun loadFromDb() {
        runCatching {
            val db = GrowthDb.db()
            GrowthDb.readMeta("semester")?.let { semester = it }
            termEnd = GrowthDb.readMeta("term_end") ?: ""
            termState = GrowthDb.readMeta("term_state") ?: "term"
            petSeq = GrowthDb.readMeta("pet_seq")?.toIntOrNull() ?: 1
            pets.clear()
            val byId = HashMap<String, Pet>()
            db.rawQuery(
                "SELECT id, owner, name, kind, chore, skin, created_at FROM ${GrowthDb.TABLE_PET} ORDER BY sort_order, created_at",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val pet = Pet(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                        c.getString(4), c.getInt(5), c.getLong(6)
                    )
                    byId[pet.id] = pet
                    pets.add(pet)
                }
            }
            db.rawQuery(
                """
                SELECT pet_id, date, school, homework, sleep, wake, brush, exam, chore,
                       submitted, by_parent, health, xp
                FROM ${GrowthDb.TABLE_DAY} ORDER BY date
                """.trimIndent(),
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val pet = byId[c.getString(0)] ?: continue
                    val record = DayRecord(c.getString(1)).apply {
                        school = c.getInt(2) != 0
                        homework = c.getInt(3) != 0
                        sleep = c.getInt(4) != 0
                        wake = c.getInt(5) != 0
                        brush = c.getInt(6) != 0
                        examGood = c.getInt(7) != 0
                        choreDone = c.getInt(8) != 0
                        submitted = c.getInt(9) != 0
                        byParent = c.getInt(10) != 0
                        health = c.getInt(11)
                        xp = c.getInt(12)
                    }
                    pet.days[record.date] = record
                }
            }
        }
    }

    private fun putMeta(db: SQLiteDatabase, key: String, value: String) {
        db.insertWithOnConflict(
            GrowthDb.TABLE_META, null,
            ContentValues().apply { put("key", key); put("value", value) },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun insertPet(db: SQLiteDatabase, pet: Pet, sortOrder: Int) {
        db.insertWithOnConflict(GrowthDb.TABLE_PET, null, pet.toValues(sortOrder), SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun insertDays(db: SQLiteDatabase, pet: Pet) {
        pet.days.values.forEach { day ->
            db.insertWithOnConflict(GrowthDb.TABLE_DAY, null, day.toValues(pet.id), SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** 一只宠物整只落库：先写宠物行，再用当天全部记录覆盖它自己的 pet_day */
    private fun persistPet(pet: Pet) {
        runCatching {
            val db = GrowthDb.db()
            db.beginTransaction()
            try {
                insertPet(db, pet, pets.indexOf(pet).coerceAtLeast(0))
                db.delete(GrowthDb.TABLE_DAY, "pet_id = ?", arrayOf(pet.id))
                insertDays(db, pet)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun defaultSemesterStart(): LocalDate {
        val now = LocalDate.now()
        return when {
            now.monthValue >= 9 -> LocalDate.of(now.year, 9, 1)
            now.monthValue == 1 -> LocalDate.of(now.year - 1, 9, 1)
            else -> LocalDate.of(now.year, 2, 17)
        }
    }

    fun semesterStart(): LocalDate = synchronized(lock) {
        ensureLoaded()
        runCatching { LocalDate.parse(semester) }.getOrElse { defaultSemesterStart() }
    }

    fun setSemesterStart(value: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val parsed = runCatching { LocalDate.parse(value.trim()) }.getOrNull() ?: return false
        semester = parsed.toString()
        GrowthDb.writeMeta("semester", semester)
        true
    }

    /** term = 上课中；summer / winter = 已经放假 */
    fun termState(): String = synchronized(lock) {
        ensureLoaded()
        termState
    }

    fun vacationLabel(): String = when (termState()) {
        "summer" -> "暑假"
        "winter" -> "寒假"
        else -> "学期中"
    }

    fun inVacation(): Boolean = termState() != "term"

    /** 学期结束日；学期进行中返回 null */
    fun semesterEnd(): LocalDate? = synchronized(lock) {
        ensureLoaded()
        runCatching { LocalDate.parse(termEnd) }.getOrNull()
    }

    /** 结束本学期并进入暑假 / 寒假 */
    fun endSemester(kind: String, end: LocalDate = LocalDate.now()): Boolean = synchronized(lock) {
        ensureLoaded()
        if (kind != "summer" && kind != "winter") return false
        val start = runCatching { LocalDate.parse(semester) }.getOrElse { defaultSemesterStart() }
        val safeEnd = if (end.isBefore(start)) start else end
        termEnd = safeEnd.toString()
        termState = kind
        GrowthDb.writeMeta("term_end", termEnd)
        GrowthDb.writeMeta("term_state", termState)
        true
    }

    /** 开启新学期：重置开学日，清掉假期状态，历史记录保留 */
    fun startNewSemester(start: LocalDate = LocalDate.now()): Boolean = synchronized(lock) {
        ensureLoaded()
        semester = start.toString()
        termEnd = ""
        termState = "term"
        GrowthDb.writeMeta("semester", semester)
        GrowthDb.writeMeta("term_end", "")
        GrowthDb.writeMeta("term_state", termState)
        true
    }

    /** 本学期的实际统计截止日：放假了就到学期结束日，上课中就到今天 */
    fun statEndDate(): LocalDate = synchronized(lock) {
        ensureLoaded()
        val today = LocalDate.now()
        val end = runCatching { LocalDate.parse(termEnd) }.getOrNull() ?: today
        if (end.isAfter(today)) today else end
    }

    fun pets(): List<Pet> = synchronized(lock) {
        ensureLoaded()
        pets.toList()
    }

    fun pet(id: String): Pet? = synchronized(lock) {
        ensureLoaded()
        pets.firstOrNull { it.id == id }
    }

    fun addPet(owner: String, name: String, kind: PetKind, chore: String): Pet = synchronized(lock) {
        ensureLoaded()
        val pet = Pet(
            id = "p" + System.currentTimeMillis().toString(36) + petSeq,
            owner = owner.trim().ifBlank { name.trim() },
            name = name.trim().ifBlank { "小可爱" },
            kind = kind.key,
            chore = chore.trim().ifBlank { "帮爸爸妈妈做一件家务" },
            skin = 0,
            createdAt = System.currentTimeMillis()
        )
        petSeq++
        pets.add(pet)
        insertPet(GrowthDb.db(), pet, pets.size - 1)
        GrowthDb.writeMeta("pet_seq", petSeq.toString())
        pet
    }

    fun updatePet(id: String, owner: String, name: String, kind: PetKind, chore: String) = synchronized(lock) {
        ensureLoaded()
        val pet = pets.firstOrNull { it.id == id } ?: return
        pet.owner = owner.trim().ifBlank { pet.owner }
        pet.name = name.trim().ifBlank { pet.name }
        pet.kind = kind.key
        pet.chore = chore.trim().ifBlank { pet.chore }
        pet.skin = pet.skin.coerceAtMost(pet.unlockedSkins - 1)
        insertPet(GrowthDb.db(), pet, pets.indexOf(pet).coerceAtLeast(0))
    }

    fun deletePet(id: String) = synchronized(lock) {
        ensureLoaded()
        pets.removeAll { it.id == id }
        val db = GrowthDb.db()
        db.beginTransaction()
        try {
            db.delete(GrowthDb.TABLE_DAY, "pet_id = ?", arrayOf(id))
            db.delete(GrowthDb.TABLE_PET, "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun record(petId: String, date: String): DayRecord? = synchronized(lock) {
        ensureLoaded()
        pets.firstOrNull { it.id == petId }?.days?.get(date)?.copy()
    }

    /**
     * 提交某一天的成长答案。
     * @return 本次提交是否新解锁了皮肤；未解锁返回 null
     */
    fun submit(
        petId: String,
        date: String,
        school: Boolean,
        homework: Boolean,
        sleep: Boolean,
        wake: Boolean,
        brush: Boolean,
        examGood: Boolean,
        choreDone: Boolean,
        byParent: Boolean = false
    ): String? = synchronized(lock) {
        ensureLoaded()
        val pet = pets.firstOrNull { it.id == petId } ?: return null
        val before = pet.unlockedSkins
        val record = pet.days.getOrPut(date) { DayRecord(date) }
        record.school = school
        record.homework = homework
        record.sleep = sleep
        record.wake = wake
        record.brush = brush
        record.examGood = examGood
        record.choreDone = choreDone
        record.submitted = true
        record.byParent = byParent
        recompute(pet)
        persistPet(pet)
        val after = pet.unlockedSkins
        if (after > before) Skins.name(pet.petKind, after - 1) else null
    }

    /** 家长端一次补交多天：只覆盖传入的日期 */
    fun batchSubmit(
        petId: String,
        records: List<DayRecord>,
        byParent: Boolean = true
    ) = synchronized(lock) {
        ensureLoaded()
        val pet = pets.firstOrNull { it.id == petId } ?: return
        records.forEach { input ->
            val record = pet.days.getOrPut(input.date) { DayRecord(input.date) }
            record.school = input.school
            record.homework = input.homework
            record.sleep = input.sleep
            record.wake = input.wake
            record.brush = input.brush
            record.examGood = input.examGood
            record.choreDone = input.choreDone
            record.submitted = true
            record.byParent = byParent
        }
        recompute(pet)
        persistPet(pet)
    }

    fun setSkin(petId: String, skin: Int) = synchronized(lock) {
        ensureLoaded()
        val pet = pets.firstOrNull { it.id == petId } ?: return
        pet.skin = skin.coerceIn(0, pet.unlockedSkins - 1)
        insertPet(GrowthDb.db(), pet, pets.indexOf(pet).coerceAtLeast(0))
    }

    fun stats(petId: String): PetStats? = synchronized(lock) {
        ensureLoaded()
        val pet = pets.firstOrNull { it.id == petId } ?: return null
        val start = semesterStart()
        val end = statEndDate()
        val list = pet.sortedDays.filter { d ->
            val date = runCatching { LocalDate.parse(d.date) }.getOrNull()
            date != null && !date.isBefore(start) && !date.isAfter(end)
        }
        PetStats(
            recordedDays = list.size,
            schoolDays = list.count { it.school },
            homeworkDays = list.count { it.homework },
            avgHealth = if (list.isEmpty()) 100 else list.map { it.health }.average().roundToInt(),
            xp = pet.totalXp,
            examGood = list.count { it.examGood },
            skins = pet.unlockedSkins
        )
    }

    /**
     * 本学期按周统计：严格按自然周（周一 ~ 周日）切分。
     * 第 1 周取包含开学日的那一周，放假后截止到学期结束日，且不超过今天。
     */
    fun weekStats(): List<WeekStat> = synchronized(lock) {
        ensureLoaded()
        val start = semesterStart()
        val end = statEndDate()
        if (end.isBefore(start)) return emptyList()
        val firstMonday = start.with(java.time.DayOfWeek.MONDAY)
        val lastSunday = end.with(java.time.DayOfWeek.SUNDAY)
        val result = mutableListOf<WeekStat>()
        var monday = firstMonday
        var index = 1
        while (!monday.isAfter(lastSunday)) {
            val weekSunday = monday.plusDays(6)
            // 第 1 周和最后一周按学期实际起止裁剪，中间周是完整的周一到周日
            val weekStart = if (monday.isBefore(start)) start else monday
            val weekEnd = if (weekSunday.isAfter(end)) end else weekSunday
            val stats = pets.map { pet ->
                val inWeek = pet.days.values.filter { d ->
                    val date = runCatching { LocalDate.parse(d.date) }.getOrNull()
                    date != null && !date.isBefore(weekStart) && !date.isAfter(weekEnd)
                }
                val prevXp = pet.days.values.filter { d ->
                    val date = runCatching { LocalDate.parse(d.date) }.getOrNull()
                    date != null && date.isBefore(weekStart)
                }.lastOrNull()?.xp ?: 0
                WeekPetStat(
                    petId = pet.id,
                    name = pet.name,
                    owner = pet.owner,
                    submitted = inWeek.size,
                    school = inWeek.count { it.school },
                    homework = inWeek.count { it.homework },
                    avgHealth = if (inWeek.isEmpty()) 0 else inWeek.map { it.health }.average().roundToInt(),
                    xpGain = (inWeek.lastOrNull()?.xp ?: prevXp) - prevXp,
                    examGood = inWeek.count { it.examGood }
                )
            }
            result.add(WeekStat(index, weekStart, weekEnd, stats))
            monday = monday.plusDays(7)
            index++
        }
        result
    }

    fun greetingTopics(): List<GreetingTopic> = GREETINGS

    /** 每只宠物自己的作息表，第一次用到时从 growth_meta 读，不存在就用默认 */
    fun schedule(petId: String): PetSchedule = synchronized(lock) {
        ensureLoaded()
        schedules[petId] ?: PetSchedule.fromJson(GrowthDb.readMeta("schedule_$petId")).also {
            schedules[petId] = it
        }
    }

    fun saveSchedule(petId: String, schedule: PetSchedule) = synchronized(lock) {
        ensureLoaded()
        schedules[petId] = schedule
        GrowthDb.writeMeta("schedule_$petId", schedule.toJson())
    }

    /** 互动场景：院子 / 客厅，家长可选，全局一个 */
    fun scenePlace(): String = GrowthDb.readMeta(SCENE_PLACE) ?: "yard"

    fun setScenePlace(value: String) {
        GrowthDb.writeMeta(SCENE_PLACE, if (value == "living") "living" else "yard")
    }

    fun saveChat(petId: String, date: String, slot: SceneSlot, answers: Map<String, Boolean>) = synchronized(lock) {
        ensureLoaded()
        val json = JSONObject()
        answers.forEach { (k, v) -> json.put(k, v) }
        GrowthDb.db().insertWithOnConflict(
            GrowthDb.TABLE_CHAT, null,
            ContentValues().apply {
                put("pet_id", petId)
                put("date", date)
                put("slot", slot.key)
                put("answers", json.toString())
                put("updated_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun chat(petId: String, date: String, slot: SceneSlot): Map<String, Boolean> = synchronized(lock) {
        ensureLoaded()
        val result = HashMap<String, Boolean>()
        runCatching {
            GrowthDb.db().rawQuery(
                "SELECT answers FROM ${GrowthDb.TABLE_CHAT} WHERE pet_id=? AND date=? AND slot=?",
                arrayOf(petId, date, slot.key)
            ).use { c ->
                if (c.moveToFirst()) {
                    val o = JSONObject(c.getString(0))
                    o.keys().forEach { k -> result[k] = o.optBoolean(k) }
                }
            }
        }
        result
    }

    /** 今天所有互动里已经回答过的内容，任务弹窗拿它做预填 */
    fun todayAnswers(petId: String): Map<String, Boolean> = synchronized(lock) {
        val date = todayKey()
        val merged = HashMap<String, Boolean>()
        SceneSlot.values().filter { it.isMeal }.forEach { slot ->
            merged.putAll(chat(petId, date, slot))
        }
        merged
    }

    /** 某个宠物在某个题目上的真实情况：没提交按“没完成”回答 */
    fun answer(pet: Pet, topicIndex: Int): Pair<Boolean, Boolean> {
        val topic = GREETINGS[topicIndex % GREETINGS.size]
        val date = when (topic.label) {
            "睡觉" -> LocalDate.now().minusDays(1).toString()
            else -> todayKey()
        }
        val record = pet.days[date]
            ?: return false to false
        val yes = when (topic.label) {
            "作业" -> record.homework
            "上学" -> record.school
            "睡觉" -> record.sleep
            "起床" -> record.wake
            else -> record.brush
        }
        return yes to true
    }

    /** 今天还没提交的项目，用于单只宠物时提醒主人 */
    fun missingToday(pet: Pet): List<String> {
        val record = pet.today() ?: return listOf("按时上学", "按时写作业", "按时睡觉", "按时起床", "按时刷牙")
        val missing = mutableListOf<String>()
        if (!record.school) missing.add("按时上学")
        if (!record.homework) missing.add("按时写作业")
        if (!record.sleep) missing.add("按时睡觉")
        if (!record.wake) missing.add("按时起床")
        if (!record.brush) missing.add("按时刷牙")
        return missing
    }

    private fun recompute(pet: Pet) {
        var health = 100
        var xp = 0
        pet.days.values.forEach { day ->
            var delta = 0
            delta += when {
                day.school -> 2
                day.choreDone -> 0
                else -> -14
            }
            delta += if (day.sleep) 2 else -4
            delta += if (day.wake) 2 else -4
            delta += if (day.brush) 2 else -4
            health = (health + delta).coerceIn(0, 100)
            if (day.homework) xp += 10
            day.health = health
            day.xp = xp
        }
        if (pet.skin > pet.unlockedSkins - 1) pet.skin = pet.unlockedSkins - 1
    }
}