package com.aitv.launcher.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityParentGrowthBinding
import com.aitv.launcher.databinding.ItemSettingBinding
import com.aitv.launcher.growth.FarmStore
import com.aitv.launcher.growth.GrowthStore
import com.aitv.launcher.growth.Pet
import com.aitv.launcher.growth.PetKind
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.toast
import java.time.LocalDate

/** 家长设置：添加 / 编辑宠物、学期、密码，以及家长端二维码 */
class ParentGrowthActivity : BaseActivity() {

    private lateinit var binding: ActivityParentGrowthBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityParentGrowthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.parentRows.visibility = android.view.View.INVISIBLE
        PinGateDialog(
            this,
            onSuccess = {
                binding.parentRows.visibility = android.view.View.VISIBLE
                buildRows()
                binding.parentRows.post { binding.parentRows.getChildAt(0)?.requestFocus() }
            },
            onCancel = { finish() },
            subtitleText = "请输入 4 位家长密码，验证后进入成长设置"
        ).show()
    }

    override fun onResume() {
        super.onResume()
        if (binding.parentRows.visibility == android.view.View.VISIBLE) buildRows()
    }

    private fun buildRows() {
        binding.parentRows.removeAllViews()

        addRow("添加宠物", "取名字、选小猫 / 小狗 / 小兔，并约定缺粮时孩子要做的事", "领养一只") {
            editPet(null)
        }

        val pets = GrowthStore.pets()
        pets.forEach { pet ->
            val grade = QuizStore.grade(pet.id)
            addRow(
                "${pet.name} · ${pet.petKind.label}",
                "主人：${pet.owner} · 年级：${if (grade > 0) QuizStore.gradeLabel(grade) else "未设置"} · " +
                    "缺粮任务：${pet.chore} · 已解锁 ${pet.unlockedSkins}/4 套皮肤",
                "编辑"
            ) {
                editPet(pet)
            }
            addRow(
                "${pet.name} 的作息时间",
                "吃饭、上课、写作业、刷牙、睡觉的时间都能单独改",
                "调整"
            ) {
                ScheduleDialog(this, pet) { buildRows() }.show()
            }
        }

        addRow(
            "互动场景",
            "吃饭和自由活动时，宠物们在院子里或客厅里见面",
            if (GrowthStore.scenePlace() == "living") "客厅" else "院子"
        ) {
            val options = arrayOf("院子", "客厅")
            AlertDialog.Builder(this)
                .setTitle("互动场景")
                .setItems(options) { _, which ->
                    GrowthStore.setScenePlace(if (which == 0) "yard" else "living")
                    toast("互动场景已改为${options[which]}")
                    buildRows()
                }
                .show()
        }

        if (pets.isEmpty()) {
            addRow("还没有宠物", "先领养一只，萌宠家园才会出现宠物卡", "去添加") {
                editPet(null)
            }
        }

        addRow(
            "学期开始",
            "成长故事按实际自然周（周一至周日）分周统计，格式 2026-09-01",
            GrowthStore.semesterStart().toString()
        ) {
            editText("学期开始", GrowthStore.semesterStart().toString(), numeric = false) { value ->
                if (GrowthStore.setSemesterStart(value)) {
                    toast("学期开始已改为 $value")
                    buildRows()
                } else {
                    toast("日期格式不对，请输入 yyyy-MM-dd")
                }
            }
        }

        val end = GrowthStore.semesterEnd()
        addRow(
            "学期状态",
            if (end != null) "本学期已结束，假期里提交的记录不计入学期统计" else "学期进行中，成长故事会随每周记录自动延长",
            if (end != null) "${GrowthStore.vacationLabel()} · 结束于 $end" else "上课中 · 第 ${GrowthStore.weekStats().size} 周"
        ) {
            val weeks = GrowthStore.weekStats()
            AlertDialog.Builder(this)
                .setTitle("学期统计说明")
                .setMessage(
                    buildString {
                        append("开学日：${GrowthStore.semesterStart()}\n")
                        append("学期状态：${GrowthStore.vacationLabel()}\n")
                        append("统计截止：${GrowthStore.statEndDate()}\n")
                        append("周数：共 ${weeks.size} 周\n\n")
                        append("每一周固定按自然周计算（周一至周日）；开学那一周从开学日算起，")
                        append("结束那一周算到学期最后一天，中间都是完整的周一到周日。")
                    }
                )
                .setPositiveButton("知道了", null)
                .show()
        }

        if (end == null) {
            addRow(
                "结束本学期",
                "把今天设为学期最后一天，并进入暑假或寒假；已记录的数据全部保留",
                "去结束"
            ) {
                AlertDialog.Builder(this)
                    .setTitle("结束本学期，进入哪个假期？")
                    .setItems(arrayOf("放暑假", "放寒假")) { _, which ->
                        val kind = if (which == 0) "summer" else "winter"
                        GrowthStore.endSemester(kind)
                        toast("本学期已结束，现在${GrowthStore.vacationLabel()}")
                        buildRows()
                    }
                    .show()
            }
        }
        addRow(
            "开启新学期",
            "把开学日设为今天并退出假期状态；旧的每日记录和成长值都保留，等级不设上限继续累加",
            "开始新学期"
        ) {
            AlertDialog.Builder(this)
                .setTitle("开启新学期")
                .setMessage("开学日将设为今天（${java.time.LocalDate.now()}），历史记录保留。")
                .setPositiveButton("确定开启") { _, _ ->
                    GrowthStore.startNewSemester()
                    toast("新学期已开始")
                    buildRows()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        addRow(
            "生成家长端二维码",
            "手机连同一 Wi-Fi 扫码，输入密码后可对每只宠物补交最近 30 天",
            "生成"
        ) {
            ParentQrDialog(this).show()
        }

        addRow("成长规则", "食物、健康、成长值、皮肤和生病分别怎么算", "查看") {
            AlertDialog.Builder(this)
                .setTitle("成长规则")
                .setMessage(
                    "食物：按时上学，当天就有食物；没上学就要帮爸妈做一件事换买粮钱，否则宠物饿肚子。\n\n" +
                        "成长：按时写完作业 +10 成长值，攒够 60 升一级；不写作业当天不成长。\n\n" +
                        "健康：按时睡觉 / 起床 / 刷牙各 +2；没做到各 -4；没食物 -14。\n\n" +
                        "生病：今天没食物又没换粮，或连续 3 天健康度低于 80，宠物会生病。\n\n" +
                        "皮肤：考试考得好，每考好一次解锁一套新皮肤，最多 4 套。\n\n" +
                        "问候：多只宠物会互相问「你的主人今天作业做完了没」，没提交就按「没完成」回答。"
                )
                .setPositiveButton("知道了", null)
                .show()
        }

        addRow(
            "家长端补交说明",
            "手机上勾选「提交」的日期才会写入；未勾选的日期不会删除电视上已有记录",
            "了解"
        ) {
            AlertDialog.Builder(this)
                .setTitle("家长端怎么用")
                .setMessage(
                    "1. 点「生成家长端二维码」，手机扫码打开页面；\n" +
                        "2. 输入 4 位家长密码；\n" +
                        "3. 选择宠物，逐日勾选上学 / 作业 / 睡觉 / 起床 / 刷牙 / 考试 / 换粮；\n" +
                        "4. 只提交勾选了日期的行，保存后电视端立即重新计算健康和成长。\n\n" +
                        "服务只在二维码窗口打开时运行，关掉窗口就停止。"
                )
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    private fun addRow(title: String, desc: String, value: String, onClick: () -> Unit) {
        val view = layoutInflater.inflate(R.layout.item_setting, binding.parentRows, false)
        val row = ItemSettingBinding.bind(view)
        row.settingTitle.text = title
        row.settingDesc.text = desc
        row.settingValue.text = value
        row.settingDesc.setPadding(0, dp(3f), 0, 0)
        view.focusScale(1.02f, 6f)
        view.setOnClickListener { onClick() }
        binding.parentRows.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(88f)
            )
        )
    }

    /** 添加 / 编辑宠物：姓名、主人、类型、年级、缺粮任务 */
    private fun editPet(existing: Pet?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(6f), dp(24f), dp(4f))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun label(text: String) {
            box.addView(TextView(this).apply {
                this.text = text
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                setPadding(0, dp(10f), 0, dp(2f))
            })
        }

        fun field(initial: String, hint: String): EditText {
            val input = EditText(this).apply {
                setText(initial)
                setSelection(text.length)
                this.hint = hint
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.light_text))
                setHintTextColor(Color.GRAY)
                inputType = InputType.TYPE_CLASS_TEXT
                id = android.view.View.generateViewId()
            }
            // 遥控器上下键本来是输入框内部移光标，会把焦点困在输入框里；
            // 这里改成上下键直接把焦点交给相邻控件（按 nextFocusUp/DownId 走），
            // 遥控器才能从姓名一路走到类型、年级和保存按钮
            input.setOnKeyListener { v, keyCode, ev ->
                if (ev.action == android.view.KeyEvent.ACTION_DOWN &&
                    (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP ||
                        keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN)
                ) {
                    val targetId = if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                        v.nextFocusUpId
                    } else {
                        v.nextFocusDownId
                    }
                    val target = if (targetId != android.view.View.NO_ID) {
                        v.rootView.findViewById<View>(targetId)
                    } else {
                        null
                    }
                    if (target != null) {
                        v.clearFocus()
                        target.requestFocus()
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
            box.addView(input, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            return input
        }

        label("孩子姓名")
        val owner = field(existing?.owner ?: "", "例如：小金")

        label("宠物名称")
        val name = field(existing?.name ?: "", "例如：小橘")

        label("宠物类型")
        var kind = existing?.petKind ?: PetKind.CAT
        val chips = LinkedHashMap<PetKind, TextView>()
        val kindRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
        }
        fun refreshChips() {
            chips.forEach { (k, chip) ->
                chip.isSelected = k == kind
                chip.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (k == kind) R.color.light_accent else R.color.light_text
                    )
                )
            }
        }
        PetKind.values().forEach { k ->
            val chip = TextView(this).apply {
                text = k.label
                textSize = 15f
                gravity = Gravity.CENTER
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
                isFocusable = true
                isClickable = true
                id = View.generateViewId()
                focusScale(1.02f, 3f)
                setOnClickListener {
                    kind = k
                    refreshChips()
                }
            }
            kindRow.addView(chip, LinearLayout.LayoutParams(0, dp(46f), 1f).apply {
                setMargins(dp(3f), dp(4f), dp(3f), dp(4f))
            })
            chips[k] = chip
        }
        box.addView(kindRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        refreshChips()

        // 孩子年级：领养 / 编辑的时候一起设，知识挑战就按这个年级出题
        label("孩子年级")
        var grade = existing?.let { QuizStore.grade(it.id) } ?: 0
        if (grade <= 0) grade = QuizStore.maxGrade().takeIf { it > 0 } ?: 1
        val gradeChips = LinkedHashMap<Int, TextView>()
        val gradeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
        }
        fun refreshGradeChips() {
            gradeChips.forEach { (g, chip) ->
                chip.isSelected = g == grade
                chip.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (g == grade) R.color.light_accent else R.color.light_text
                    )
                )
            }
        }
        (1..QuizStore.MAX_GRADE).forEach { g ->
            val chip = TextView(this).apply {
                text = QuizStore.gradeLabel(g)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(14f), 0, dp(14f), 0)
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_cream)
                isFocusable = true
                isClickable = true
                id = View.generateViewId()
                focusScale(1.02f, 3f)
                setOnClickListener {
                    grade = g
                    refreshGradeChips()
                }
            }
            gradeRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)
            ).apply {
                setMargins(dp(3f), dp(4f), dp(3f), dp(4f))
            })
            gradeChips[g] = chip
        }
        box.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(gradeRow, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        refreshGradeChips()
        box.addView(TextView(this).apply {
            text = "每年 6 月 30 日自动升一个年级，九年级封顶"
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.light_text_faint))
            setPadding(0, dp(2f), 0, dp(4f))
        })

        label("缺粮时孩子要做的事")
        val chore = field(existing?.chore ?: "帮爸爸妈妈做一件家务", "例如：给爸妈捶背 10 分钟")

        // 显式接好上下焦点：姓名 ⇄ 宠物名称 → 类型 → 年级 → 缺粮任务 → 按钮
        val firstKindChip = chips.values.firstOrNull()
        val currentGradeChip = gradeChips[grade] ?: gradeChips.values.firstOrNull()
        owner.nextFocusDownId = name.id
        name.nextFocusUpId = owner.id
        if (firstKindChip != null) name.nextFocusDownId = firstKindChip.id
        chips.values.forEach { chip ->
            chip.nextFocusUpId = name.id
            currentGradeChip?.let { chip.nextFocusDownId = it.id }
        }
        gradeChips.values.forEach { chip ->
            firstKindChip?.let { chip.nextFocusUpId = it.id }
            chip.nextFocusDownId = chore.id
        }
        currentGradeChip?.let { chore.nextFocusUpId = it.id }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "添加宠物" else "编辑 ${existing.name}")
            .setView(scroll)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .apply {
                if (existing != null) setNeutralButton("删除", null)
            }
            .create()

        dialog.setOnShowListener {
            // 按钮是 dialog 自有控件，show 之后才知道 id；把「缺粮任务」往下接到「保存」
            val okBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            if (okBtn != null) {
                chore.nextFocusDownId = okBtn.id
                okBtn.nextFocusUpId = chore.id
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (name.text.isBlank()) {
                    toast("请给宠物取个名字")
                    return@setOnClickListener
                }
                if (existing == null) {
                    val pet = GrowthStore.addPet(
                        owner.text.toString(),
                        name.text.toString(),
                        kind,
                        chore.text.toString()
                    )
                    QuizStore.setGrade(pet.id, grade)
                    toast("已领养 ${name.text.toString().trim()}，年级${QuizStore.gradeLabel(grade)}")
                } else {
                    GrowthStore.updatePet(
                        existing.id,
                        owner.text.toString(),
                        name.text.toString(),
                        kind,
                        chore.text.toString()
                    )
                    QuizStore.setGrade(existing.id, grade)
                    toast("已保存")
                }
                dialog.dismiss()
                buildRows()
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    val confirm = AlertDialog.Builder(this)
                        .setTitle("删除 ${existing.name}？")
                        .setMessage("这只宠物的全部成长记录会一起删除，无法恢复。")
                        .setPositiveButton("删除") { _, _ ->
                            GrowthStore.deletePet(existing.id)
                            QuizStore.purge(existing.id)
                            FarmStore.purge(existing.id)
                            dialog.dismiss()
                            buildRows()
                            toast("已删除 ${existing.name}")
                        }
                        .setNegativeButton("取消", null)
                        .create()
                    // 遥控场景：默认焦点落在「删除」，避免方向键乱跳后误点「取消」
                    confirm.setOnShowListener {
                        confirm.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
                    }
                    confirm.show()
                }
            }
        }
        dialog.show()
    }

    /** 单行文本编辑框 */
    private fun editText(
        title: String,
        initial: String,
        numeric: Boolean,
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            setText(initial)
            setSelection(text.length)
            setTextColor(ContextCompat.getColor(context, R.color.light_text))
            setHintTextColor(Color.GRAY)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(24f), dp(8f), dp(24f), 0)
        }
        container.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("保存") { _, _ -> onSave(input.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .show()
    }
}