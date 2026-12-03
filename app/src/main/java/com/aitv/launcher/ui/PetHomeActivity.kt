package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import com.aitv.launcher.databinding.ActivityPetHomeBinding
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.ScenePlace
import com.aitv.launcher.growth.SceneSlot
import com.aitv.launcher.growth.SlotTime
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 萌宠家园：按当前作息时间把宠物放进对应场景。
 *
 * 遥控器：
 * - 左右切换宠物；
 * - OK 打开当前活动（吃饭时间是互动问答，其他时间是今天的任务）；
 * - 上键到“家长设置”，返回键回成长首页。
 */
class PetHomeActivity : Activity() {

    private lateinit var binding: ActivityPetHomeBinding
    private var selectedIndex = 0
    private var speakerIndex = 0
    private var pets: List<Pet> = emptyList()
    private var currentSlot: SlotTime = SlotTime(SceneSlot.FREE, 20 * 60, 21 * 60)
    private var ticker: Handler? = null

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ticker?.postDelayed(this, 30_000)
        }
    }

    /** 多只宠物时轮流说话，像在聊天，不会四只一起挤满屏幕 */
    private val bubbleTick = object : Runnable {
        override fun run() {
            val list = visiblePets()
            if (list.size > 1) {
                speakerIndex = (speakerIndex + 1) % list.size
                binding.sceneView.bubbles = buildBubbles(list, currentSlot.slot)
            }
            ticker?.postDelayed(this, 7_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPetHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.btnParent.setOnClickListener { openParent() }
        binding.btnEmptyAdd.setOnClickListener { openParent() }
        binding.sceneFocus.setOnClickListener { openAction() }
        binding.sceneFocus.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    moveSelection(-1)
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    moveSelection(1)
                    true
                }
                KeyEvent.KEYCODE_MENU -> {
                    openParent()
                    true
                }
                else -> false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        ticker?.removeCallbacks(tick)
        ticker?.removeCallbacks(bubbleTick)
        ticker = Handler(Looper.getMainLooper()).also {
            it.post(tick)
            it.postDelayed(bubbleTick, 7_000)
        }
    }

    override fun onPause() {
        ticker?.removeCallbacks(tick)
        ticker?.removeCallbacks(bubbleTick)
        ticker = null
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentFocus == null) {
            if (pets.isEmpty()) binding.btnEmptyAdd.requestFocus() else binding.sceneFocus.requestFocus()
        }
    }

    private fun openParent() {
        startActivity(Intent(this, ParentGrowthActivity::class.java))
    }

    private fun moveSelection(delta: Int) {
        val list = visiblePets()
        if (list.isEmpty()) return
        selectedIndex = (selectedIndex + delta + list.size) % list.size
        binding.sceneView.selectedIndex = selectedIndex
        speakerIndex = selectedIndex
        binding.sceneView.bubbles = buildBubbles(list, currentSlot.slot)
    }

    private fun visiblePets(): List<Pet> =
        if (currentSlot.slot.isMeal) pets.filter { !it.sick } else pets

    private fun refresh() {
        pets = GrowthStore.pets()
        val empty = pets.isEmpty()
        binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        binding.btnParent.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        binding.sceneView.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        binding.sceneChip.visibility = if (empty) View.INVISIBLE else View.VISIBLE

        binding.petSubtitle.text = "今天 " +
            SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date()) +
            " · ${pets.size} 只宠物" +
            if (GrowthStore.inVacation()) " · ${GrowthStore.vacationLabel()}中" else ""

        if (empty) {
            binding.petHint.text = "还没有宠物。先到家长设置里添加：取个名字，选小猫、小狗或小兔，再约定缺粮时孩子要做的事。"
            binding.btnEmptyAdd.post { binding.btnEmptyAdd.requestFocus() }
            return
        }

        val schedule = GrowthStore.schedule(pets.first().id)
        // 放假期间不跑上学作息，宠物都在互动场景里自由活动
        val vacation = GrowthStore.inVacation()
        currentSlot = if (vacation) SlotTime(SceneSlot.FREE, 0, 24 * 60) else schedule.slotNow()
        val place = if (vacation) ScenePlace.MEAL else currentSlot.slot.place
        val slot = currentSlot.slot

        val shown = visiblePets()
        if (selectedIndex >= shown.size) selectedIndex = 0

        val resting = pets.filter { it.sick }.map { it.owner + "的" + it.name }
        // 互动场景里生病的宠物不出现，其他场景让它在窝里打吊瓶
        val scenePets = when {
            slot.isMeal -> pets.filter { !it.sick }
            else -> pets
        }

        binding.sceneView.outdoor = GrowthStore.scenePlace() == "yard"
        binding.sceneView.slot = currentSlot
        binding.sceneView.place = place
        binding.sceneView.pets = scenePets
        binding.sceneView.selectedIndex = selectedIndex.coerceAtMost((scenePets.size - 1).coerceAtLeast(0))
        binding.sceneView.restingNames = if (slot.isMeal) resting else emptyList()
        binding.sceneView.bubbles = buildBubbles(scenePets, slot)

        binding.sceneChip.text = if (vacation) {
            "${GrowthStore.vacationLabel()} · 不按上课时间，宠物在${if (binding.sceneView.outdoor) "院子" else "客厅"}里玩"
        } else {
            "${slot.label} ${currentSlot.startText()}–${currentSlot.endText()} · " +
                when (place) {
                    ScenePlace.MEAL -> if (binding.sceneView.outdoor) "院子" else "客厅"
                    ScenePlace.CLASS -> "教室"
                    ScenePlace.HOMEWORK -> "书桌"
                    ScenePlace.SLEEP -> "卧室 · 都睡了"
                    ScenePlace.NEST -> "窝里"
                }
        }

        binding.petHint.text = hintFor(slot)

        binding.sceneFocus.post {
            if (currentFocus == null) binding.sceneFocus.requestFocus()
        }
    }

    private fun hintFor(slot: SceneSlot): String = when {
        GrowthStore.inVacation() ->
            "现在是${GrowthStore.vacationLabel()}，宠物不用上学，在${if (binding.sceneView.outdoor) "院子" else "客厅"}里玩；" +
                "按 OK 可以看今天提交了没有，家长设置里能开启新学期。"
        pets.size == 1 && slot.isMeal ->
            "现在正是${slot.label}时间，按 OK 和${pets.first().name}聊聊今天的情况；答案会预填到今天的任务里。"
        pets.size > 1 && slot.isMeal ->
            "现在是${slot.label}时间，${visiblePets().size} 只宠物都在${if (binding.sceneView.outdoor) "院子" else "客厅"}里，左右键换宠物，OK 和它聊聊。"
        slot == SceneSlot.SLEEP -> "都睡啦。按时睡觉、起床、刷牙能让宠物更健康；按 OK 看今天的任务。"
        slot == SceneSlot.CLASS_AM || slot == SceneSlot.CLASS_PM ->
            "上课时间，每只宠物在自己的教室里。按 OK 查看今天的任务。"
        slot == SceneSlot.HOMEWORK -> "写作业时间，认真写完作业宠物才能长大。按 OK 提交今天的任务。"
        else -> "宠物在窝里。按 OK 查看今天的任务，菜单键进家长设置。"
    }

    private fun buildBubbles(list: List<Pet>, slot: SceneSlot): Map<String, String> {
        val map = HashMap<String, String>()
        if (list.isEmpty()) return map
        val speaker = list[speakerIndex.coerceIn(0, list.size - 1)]
        map[speaker.id] = when {
            speaker.sick -> "我生病了，在窝里打吊瓶…"
            slot == SceneSlot.SLEEP -> "晚安，${speaker.owner}。"
            slot.isMeal && list.size == 1 -> singleBubble(speaker, slot)
            slot.isMeal -> greetingBubble(speaker, list.indexOf(speaker), list)
            else -> singleBubble(speaker, slot)
        }
        return map
    }

    private fun singleBubble(pet: Pet, slot: SceneSlot): String {
        val missing = GrowthStore.missingToday(pet)
        return when {
            missing.isEmpty() -> "主人今天全部完成啦，${pet.name}好开心！"
            slot == SceneSlot.BREAKFAST -> "早饭吃啦，主人今天${missing.first()}还没完成哦"
            else -> "主人，今天的${missing.take(2).joinToString("、")}还没提交哦"
        }
    }

    private fun greetingBubble(pet: Pet, index: Int, list: List<Pet>): String {
        val topics = GrowthStore.greetingTopics()
        val topicIndex = index % topics.size
        val topic = topics[topicIndex]
        val asker = list[(index - 1 + list.size) % list.size]
        val (yes, submitted) = GrowthStore.answer(pet, topicIndex)
        val answer = when {
            !submitted -> "还没提交，先算没完成吧"
            yes -> topic.yes
            else -> topic.no
        }
        return "「${asker.name}」问：${topic.question}\n答：$answer"
    }

    private fun openAction() {
        val list = visiblePets()
        if (list.isEmpty()) return
        val pet = list[selectedIndex.coerceIn(0, list.size - 1)]
        val slot = currentSlot.slot
        if (slot.isMeal) {
            val answered = GrowthStore.chat(pet.id, GrowthStore.todayKey(), slot).isNotEmpty()
            if (!answered) {
                MealDialog(this, pet, slot) {
                    refresh()
                    binding.sceneFocus.requestFocus()
                }.show()
                return
            }
        }
        PetTaskDialog(this, pet.id) {
            refresh()
            binding.sceneFocus.requestFocus()
        }.show()
    }
}