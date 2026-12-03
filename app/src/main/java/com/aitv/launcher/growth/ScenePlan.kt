package com.aitv.launcher.growth

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.max

/** 一天里的活动段落，宠物的动作、场景、互动都由它决定 */
enum class SceneSlot(
    val key: String,
    val label: String,
    val start: Int,
    val end: Int,
    val place: ScenePlace
) {
    BRUSH_AM("brush_am", "刷牙", 6 * 60, 7 * 60, ScenePlace.NEST),
    BREAKFAST("breakfast", "早饭", 7 * 60, 8 * 60, ScenePlace.MEAL),
    CLASS_AM("class_am", "上午上课", 8 * 60, 12 * 60, ScenePlace.CLASS),
    LUNCH("lunch", "午饭", 12 * 60, 13 * 60, ScenePlace.MEAL),
    NAP("nap", "午睡", 13 * 60, 14 * 60, ScenePlace.NEST),
    CLASS_PM("class_pm", "下午上课", 14 * 60, 18 * 60, ScenePlace.CLASS),
    DINNER("dinner", "晚饭", 18 * 60, 19 * 60, ScenePlace.MEAL),
    HOMEWORK("homework", "写作业", 19 * 60, 20 * 60, ScenePlace.HOMEWORK),
    FREE("free", "自由活动", 20 * 60, 21 * 60, ScenePlace.NEST),
    BRUSH_PM("brush_pm", "睡前刷牙", 21 * 60, 22 * 60, ScenePlace.NEST),
    SLEEP("sleep", "睡觉", 22 * 60, 6 * 60, ScenePlace.SLEEP);

    val isMeal: Boolean get() = place == ScenePlace.MEAL

    /** 这一段的互动问题 */
    fun questions(): List<SceneQuestion> = when (this) {
        BREAKFAST -> listOf(
            SceneQuestion("sleep", "昨晚按时睡觉了吗？", true),
            SceneQuestion("wake", "今天早上按时起床了吗？", false),
            SceneQuestion("brush", "起床后刷牙了吗？", true),
            SceneQuestion("eat", "早饭好好吃了吗？", false)
        )
        LUNCH -> listOf(
            SceneQuestion("wake", "今天按时起床了吗？", false),
            SceneQuestion("brush", "早上刷牙了吗？", true),
            SceneQuestion("school", "上午按时上学了吗？", false),
            SceneQuestion("eat", "午饭吃饱了吗？", true)
        )
        DINNER -> listOf(
            SceneQuestion("class", "课堂上积极思考、举手了吗？", false),
            SceneQuestion("friend", "和小朋友友好相处了吗？", true),
            SceneQuestion("story", "有故事想讲给爸爸妈妈听吗？", false)
        )
        else -> emptyList()
    }

    companion object {
        fun of(key: String): SceneSlot? = values().firstOrNull { it.key == key }
    }
}

/** 互动问题的场景：每个问题对应孩子当天的一件小事 */
data class SceneQuestion(val key: String, val text: String, val defaultYes: Boolean)

/** 活动发生在哪儿，决定画什么背景 */
enum class ScenePlace { NEST, MEAL, CLASS, HOMEWORK, SLEEP }

/** 一段作息的起止时间，分钟数，支持跨零点（睡觉 22:00→06:00） */
data class SlotTime(val slot: SceneSlot, val start: Int, val end: Int) {

    fun contains(minute: Int): Boolean =
        if (start <= end) minute >= start && minute < end
        else minute >= start || minute < end

    fun startText(): String = text(start)
    fun endText(): String = text(end)

    fun durationText(): String {
        val len = if (end > start) end - start else end + 24 * 60 - start
        val h = len / 60
        val m = len % 60
        return if (m == 0) "${h}小时" else "${h}小时${m}分"
    }

    companion object {
        private val fmt = DateTimeFormatter.ofPattern("HH:mm")
        fun text(minute: Int): String {
            val m = ((minute % (24 * 60)) + 24 * 60) % (24 * 60)
            return LocalTime.of(m / 60, m % 60).format(fmt)
        }
    }
}

/**
 * 一个宠物的一天作息。默认值来自 SceneSlot，家长可以按宠物单独改。
 * 改过的段落存 growth_schedule，没存过的用默认。
 */
class PetSchedule(private val overrides: MutableMap<String, SlotTime> = mutableMapOf()) {

    fun slots(): List<SlotTime> = SceneSlot.values().map { slot ->
        overrides[slot.key] ?: SlotTime(slot, slot.start, slot.end)
    }

    fun slotNow(minute: Int = LocalTime.now().let { it.hour * 60 + it.minute }): SlotTime {
        val all = slots()
        return all.firstOrNull { it.contains(minute) }
            ?: all.firstOrNull { it.slot == SceneSlot.SLEEP }
            ?: all.first()
    }

    fun next(minute: Int = LocalTime.now().let { it.hour * 60 + it.minute }): SlotTime {
        val all = slots().sortedBy { it.start }
        return all.firstOrNull { it.start > minute } ?: all.first()
    }

    fun override(slot: SceneSlot, start: Int, end: Int) {
        overrides[slot.key] = SlotTime(slot, clamp(start), clamp(end))
    }

    fun reset(slot: SceneSlot) {
        overrides.remove(slot.key)
    }

    fun toJson(): String {
        val array = JSONArray()
        overrides.values.forEach { t ->
            array.put(JSONObject().apply {
                put("slot", t.slot.key)
                put("start", t.start)
                put("end", t.end)
            })
        }
        return array.toString()
    }

    companion object {
        fun clamp(minute: Int): Int = max(0, minute) % (24 * 60)

        fun fromJson(text: String?): PetSchedule {
            val schedule = PetSchedule()
            if (text.isNullOrBlank()) return schedule
            runCatching {
                val array = JSONArray(text)
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val slot = SceneSlot.of(o.optString("slot")) ?: continue
                    schedule.override(slot, o.optInt("start", slot.start), o.optInt("end", slot.end))
                }
            }
            return schedule
        }
    }
}