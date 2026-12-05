package com.aitv.launcher.ui

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityFarmBinding
import com.aitv.launcher.growth.FarmStore
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.WordTips
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome

/**
 * 开心农场：每个孩子一块地，种胡萝卜 / 大白菜。
 * 成长值满 100 可以收获，收完要重新选一种种下去。
 */
class FarmActivity : BaseActivity() {

    /** 开心农场是场景动画，手机上也要横屏 */
    override val gameLandscape: Boolean = true

    private lateinit var binding: ActivityFarmBinding
    private var selectedPetId: String? = null
    /** 植物旁边的背单词小提示，随机轮播 */
    private var wordTips: WordTips.Player? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFarmBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.btnFarmBack.focusScale(1.04f, 6f)
        binding.btnFarmBack.setOnClickListener { finish() }
        binding.btnSeedCarrot.focusScale(1.04f, 6f)
        binding.btnSeedCabbage.focusScale(1.04f, 6f)
        binding.btnHarvest.focusScale(1.04f, 6f)
        binding.btnSeedCarrot.setOnClickListener { seed(FarmStore.PLANTS[0]) }
        binding.btnSeedCabbage.setOnClickListener { seed(FarmStore.PLANTS[1]) }
        binding.btnHarvest.setOnClickListener { harvest() }
        wordTips = WordTips.Player(binding.farmWordTip)
    }

    override fun onResume() {
        super.onResume()
        build()
        wordTips?.start()
    }

    override fun onPause() {
        wordTips?.stop()
        super.onPause()
    }

    private fun build() {
        val pets = GrowthStore.pets()
        binding.farmSubtitle.text = "每天 19:00 后结算一次：有虫 -5 健康，没虫 -1 健康；每答完一轮知识挑战 +1 健康 +1 成长值"
        if (pets.isEmpty()) {
            binding.farmTabs.removeAllViews()
            binding.farmSubtitle.text = "还没有宠物，先去家长设置里添加一只孩子吧。"
            binding.farmPlant.clear()
            binding.farmPlantName.text = "还没有孩子"
            binding.farmStage.text = ""
            binding.farmGrowthBar.progress = 0
            binding.farmGrowthText.text = ""
            binding.farmHealthText.text = ""
            binding.farmBugText.text = ""
            binding.farmTip.text = ""
            binding.btnSeedCarrot.visibility = View.GONE
            binding.btnSeedCabbage.visibility = View.GONE
            binding.btnHarvest.visibility = View.GONE
            binding.btnFarmBack.post { binding.btnFarmBack.requestFocus() }
            return
        }

        if (selectedPetId == null || pets.none { it.id == selectedPetId }) {
            selectedPetId = pets.first().id
        }
        buildTabs(pets)
        render(pets)
    }

    private fun buildTabs(pets: List<Pet>) {
        binding.farmTabs.removeAllViews()
        pets.forEach { pet ->
            val tab = TextView(this).apply {
                text = "${pet.name} · ${pet.owner}"
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
                isFocusable = true
                isClickable = true
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
                setTextColor(ContextCompat.getColor(context, R.color.light_text))
                tag = pet.id
                isSelected = pet.id == selectedPetId
                setOnClickListener { select(pet.id) }
                setOnFocusChangeListener { _, hasFocus -> if (hasFocus) select(pet.id) }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(6f), 0, dp(6f), 0)
            binding.farmTabs.addView(tab, lp)
        }
    }

    private fun select(petId: String) {
        if (selectedPetId == petId) return
        selectedPetId = petId
        for (i in 0 until binding.farmTabs.childCount) {
            binding.farmTabs.getChildAt(i).isSelected = binding.farmTabs.getChildAt(i).tag == petId
        }
        render(GrowthStore.pets())
    }

    private fun currentPet(): Pet? {
        val pets = GrowthStore.pets()
        return pets.firstOrNull { it.id == selectedPetId } ?: pets.firstOrNull()
    }

    private fun render(pets: List<Pet>) {
        val pet = pets.firstOrNull { it.id == selectedPetId } ?: pets.firstOrNull() ?: return
        selectedPetId = pet.id
        val plot = FarmStore.plot(pet.id)

        binding.farmPlantName.text = if (plot.empty) "这块地还空着" else "${plot.plant} · ${pet.owner}的地"
        binding.farmPlant.bind(plot.plant, plot.growth, plot.bugs)

        binding.farmStage.text = if (plot.empty) "选一种种下去，就从发芽期开始" else "阶段：${plot.stage}"
        binding.farmGrowthBar.progress = plot.growth
        binding.farmGrowthText.text = "成长值 ${plot.growth}/${FarmStore.MAX_GROWTH}（每答完一轮知识挑战 +1）"
        binding.farmHealthText.text = if (plot.empty) {
            "健康度：种下时默认 ${FarmStore.DEFAULT_HEALTH}"
        } else {
            "健康度 ${plot.health}（默认 ${FarmStore.DEFAULT_HEALTH}，答题 +1，封顶 ${FarmStore.HEALTH_CAP}）"
        }
        binding.farmBugText.text = when {
            plot.empty -> ""
            plot.bugs -> "土里生虫了：每天结算 -5 健康，健康回到 80 以上虫子才会走"
            else -> "没虫子：每天结算 −1 健康"
        }
        binding.farmBugText.setTextColor(
            ContextCompat.getColor(
                this,
                if (plot.bugs) R.color.growth_red else R.color.growth_green
            )
        )

        when {
            plot.empty -> {
                binding.farmTip.text = "点下面的按钮选一种植物。种下后成长值从 0、健康度从 80 开始。"
                binding.btnSeedCarrot.visibility = View.VISIBLE
                binding.btnSeedCabbage.visibility = View.VISIBLE
                binding.btnHarvest.visibility = View.GONE
            }
            plot.canHarvest -> {
                binding.farmTip.text = "已经长到成熟期，可以收获啦。收完这块地会空出来，再选一种重新种。"
                binding.btnSeedCarrot.visibility = View.GONE
                binding.btnSeedCabbage.visibility = View.GONE
                binding.btnHarvest.visibility = View.VISIBLE
            }
            else -> {
                binding.farmTip.text = "答知识挑战能让它长得更快：每轮 +1 健康、+1 成长值。成长值到 100 就能收获。"
                binding.btnSeedCarrot.visibility = View.GONE
                binding.btnSeedCabbage.visibility = View.GONE
                binding.btnHarvest.visibility = View.GONE
            }
        }

        val focus = when {
            plot.canHarvest -> binding.btnHarvest
            plot.empty -> binding.btnSeedCarrot
            else -> binding.btnFarmBack
        }
        // 焦点正在顶部孩子标签上时不要抢走，否则遥控器上下没法挑孩子
        if (!binding.farmTabs.hasFocus()) focus.post { focus.requestFocus() }
    }

    private fun seed(plant: String) {
        val pet = currentPet() ?: return
        FarmStore.plant(pet.id, plant)
        render(GrowthStore.pets())
        binding.farmTip.text = "已经种下 $plant，记得每天来答题帮它长大。"
        binding.btnFarmBack.post { binding.btnFarmBack.requestFocus() }
    }

    private fun harvest() {
        val pet = currentPet() ?: return
        val plot = FarmStore.plot(pet.id)
        if (!FarmStore.harvest(pet.id, plot.plant)) return
        render(GrowthStore.pets())
        binding.farmTip.text = "收获成功！这块地空出来了，选一种重新种下去吧。"
        binding.btnSeedCarrot.post { binding.btnSeedCarrot.requestFocus() }
    }
}
