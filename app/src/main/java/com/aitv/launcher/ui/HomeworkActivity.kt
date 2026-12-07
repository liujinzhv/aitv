package com.aitv.launcher.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityHomeworkBinding
import com.aitv.launcher.growth.HomeworkAi
import com.aitv.launcher.growth.HomeworkPhoto
import com.aitv.launcher.growth.HomeworkStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.toast
import java.io.File

/**
 * 作业助手：拍几张作业照片 → 自动按顺序拼成一张长图 → 交给大模型逐题核对。
 *
 * 只产出两样东西：没写的题（未答）和写错的题（答错）+ 错因分析；
 * 大模型被明确禁止给正确答案，本地再兜一层过滤，错题记进 homework_mistake 表。
 */
class HomeworkActivity : BaseActivity() {

    private lateinit var binding: ActivityHomeworkBinding

    private val subjectChips = LinkedHashMap<String, TextView>()
    private val gradeChips = LinkedHashMap<String, TextView>()
    // 作业助手不再让用户选科目和年级：交给模型自己按卷面判断
    private var subject = ""
    private var grade = ""

    private val photos = ArrayList<Uri>()
    private var pendingCameraUri: Uri? = null
    private var analyzing = false
    private var showingBook = false
    private var shotSeq = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeworkBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.hwCamera.setOnClickListener { takePhoto() }
        binding.hwGallery.setOnClickListener { pickPhotos() }
        binding.hwClearPhotos.setOnClickListener {
            photos.clear()
            renderPhotos()
        }
        binding.hwAnalyze.setOnClickListener { analyze() }
        binding.hwCount.setOnClickListener { toggleBook() }

        // 科目/年级选择器整块隐藏：拍完直接分析，识别交给模型
        binding.hwSubjectRow.visibility = View.GONE
        binding.hwGradeRow.visibility = View.GONE
        renderPhotos()
        refreshCount()
    }

    // ------------------------------------------------------------- 选择器

    private fun buildSubjectChips() {
        val row = binding.hwSubjectRow
        row.removeAllViews()
        subjectChips.clear()
        SUBJECTS.forEach { name ->
            val chip = chip(name, 14f, dp(40f))
            chip.setOnClickListener {
                if (subject != name) {
                    subject = name
                    paintChips()
                }
            }
            subjectChips[name] = chip
            row.addView(chip, chipParams(40f))
        }
        paintChips()
    }

    private fun buildGradeChips() {
        val row = binding.hwGradeRow
        row.removeAllViews()
        gradeChips.clear()
        GRADES.forEach { name ->
            val chip = chip(name, 13f, dp(36f))
            chip.setOnClickListener {
                if (grade != name) {
                    grade = name
                    paintChips()
                }
            }
            gradeChips[name] = chip
            row.addView(chip, chipParams(36f, 8f))
        }
        paintChips()
    }

    private fun chip(label: String, size: Float, height: Int): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = size
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setPadding(dp(14f), 0, dp(14f), 0)
        focusScale(1.06f, 4f)
        setOnFocusChangeListener { _, _ -> paintChips() }
    }

    private fun chipParams(heightDp: Float, gap: Float = 6f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(heightDp))
            .apply { setMargins(0, 0, dp(gap), 0) }

    private fun paintChips() {
        val accent = ContextCompat.getColor(this, R.color.light_accent)
        val accentSoft = ContextCompat.getColor(this, R.color.light_selected_fill)
        val dim = ContextCompat.getColor(this, R.color.light_text_dim)
        val text = ContextCompat.getColor(this, R.color.light_text)
        val stroke = ContextCompat.getColor(this, R.color.cream_stroke)
        val panel = ContextCompat.getColor(this, R.color.cream_panel)

        fun paint(c: TextView, on: Boolean) {
            c.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            c.background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                when {
                    on -> {
                        setColor(accentSoft)
                        setStroke(dp(2f), accent)
                    }
                    c.hasFocus() -> {
                        setColor(panel)
                        setStroke(dp(2f), dim)
                    }
                    else -> {
                        setColor(panel)
                        setStroke(dp(1f), stroke)
                    }
                }
            }
            c.setTextColor(if (on) accent else if (c.hasFocus()) text else dim)
        }

        subjectChips.forEach { (name, c) -> paint(c, name == subject) }
        gradeChips.forEach { (name, c) -> paint(c, name == grade) }
    }

    // ------------------------------------------------------------- 照片

    private fun takePhoto() {
        val dir = File(cacheDir, "homework_shots").apply { mkdirs() }
        val file = File(dir, "shot_${System.currentTimeMillis()}_${shotSeq++}.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrNull() ?: run {
            toast("照片目录不可用")
            return
        }
        pendingCameraUri = uri
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching { startActivityForResult(intent, REQ_CAMERA) }
            .onFailure { toast("这台设备没有可用的相机") }
    }

    private fun pickPhotos() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        runCatching { startActivityForResult(Intent.createChooser(intent, "选作业照片"), REQ_GALLERY) }
            .onFailure { toast("打不开相册") }
    }

    @Deprecated("老式回调，工程里没有 androidx.activity 依赖")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_CAMERA) pendingCameraUri = null
            return
        }
        when (requestCode) {
            REQ_CAMERA -> {
                pendingCameraUri?.let { if (!photos.contains(it)) photos.add(it) }
                pendingCameraUri = null
                renderPhotos()
            }
            REQ_GALLERY -> {
                val clip = data?.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { if (!photos.contains(it)) photos.add(it) }
                    }
                } else {
                    data?.data?.let { if (!photos.contains(it)) photos.add(it) }
                }
                renderPhotos()
            }
        }
    }

    private fun renderPhotos() {
        val row = binding.hwPhotoRow
        row.removeAllViews()
        if (photos.isEmpty()) {
            val hint = TextView(this).apply {
                text = "还没有照片：点「拍照」连拍，会按顺序拼成一张"
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text_faint))
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(hint, LinearLayout.LayoutParams(dp(520f), ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        photos.forEachIndexed { index, uri ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(ContextCompat.getColor(this@HomeworkActivity, R.color.cream_panel))
                setImageURI(uri)
            }
            box.addView(img, LinearLayout.LayoutParams(dp(84f), dp(82f)))
            val tag = TextView(this).apply {
                text = "第 ${index + 1} 张"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text_dim))
            }
            box.addView(tag)
            box.setOnClickListener {
                photos.remove(uri)
                renderPhotos()
            }
            row.addView(box, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(10f), 0) })
        }
        (binding.hwPhotoRow.parent as? HorizontalScrollView)?.post {
            binding.hwPhotoRow.parent?.requestLayout()
        }
    }

    // ------------------------------------------------------------- 分析

    private fun analyze() {
        if (analyzing) return
        if (photos.isEmpty()) {
            toast("先拍作业照片")
            return
        }
        analyzing = true
        showingBook = false
        binding.hwStatus.text = "正在拼接 ${photos.size} 张照片…"
        binding.hwResultList.removeAllViews()
        binding.hwAnalyze.text = "正在分析，别退出…"

        val snapshot = photos.toList()
        val note = binding.hwNote.text.toString().trim()
        Thread {
            val merged = HomeworkPhoto.stitch(snapshot)
            if (merged == null) {
                runOnUiThread {
                    analyzing = false
                    binding.hwAnalyze.text = "拼接并交给大模型检查"
                    binding.hwStatus.text = "照片读不出来，重拍试试"
                    toast("照片读不出来")
                }
                return@Thread
            }
            runOnUiThread { binding.hwStatus.text = "照片已拼成一张，正在逐题检查（大约需要 30 秒）" }
            HomeworkAi.analyze(merged, subject, grade, note, photos.size) { ok, items, message ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    analyzing = false
                    binding.hwAnalyze.text = "拼接并交给大模型检查"
                    if (!ok) {
                        binding.hwStatus.text = message
                        toast(message)
                        return@runOnUiThread
                    }
                    binding.hwStatus.text = if (items.isEmpty()) {
                        "检查完成：没有未答，也没发现答错"
                    } else {
                        "检查完成：${items.size} 道要留意（未答 ${items.count { it.status == "未答" }}，答错 ${items.count { it.status == "答错" }}）"
                    }
                    val filled = items.map { it.copy(subject = subject, grade = grade) }
                    val saved = HomeworkStore.save(subject, grade, filled)
                    refreshCount()
                    showResults(filled, saved)
                }
            }
        }.start()
    }

    private fun showResults(items: List<HomeworkStore.Mistake>, saved: Int) {
        val list = binding.hwResultList
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(hintText("这门作业没有发现未答或答错的题。"))
            return
        }
        if (saved > 0) list.addView(hintText("已记进错题本：$saved 条"))
        items.forEach { m ->
            list.addView(card(m))
        }
    }

    private fun toggleBook() {
        if (showingBook) {
            showingBook = false
            binding.hwResultList.removeAllViews()
            binding.hwStatus.text = "拍照上传，只找未答和答错，不给答案"
            return
        }
        showingBook = true
        val items = HomeworkStore.recent()
        binding.hwStatus.text = "错题本：共 ${HomeworkStore.count()} 条，最近的先显示"
        val list = binding.hwResultList
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(hintText("错题本还是空的。"))
            return
        }
        items.forEach { list.addView(card(it)) }
    }

    private fun refreshCount() {
        binding.hwCount.text = "错题本 ${HomeworkStore.count()}"
    }

    // ------------------------------------------------------------- 卡片

    private fun card(m: HomeworkStore.Mistake): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(ContextCompat.getColor(this@HomeworkActivity, R.color.cream_panel))
                setStroke(dp(1f), ContextCompat.getColor(this@HomeworkActivity, R.color.cream_stroke))
            }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        val head = TextView(this).apply {
            text = buildString {
                append(if (m.subject.isBlank()) "" else "${m.subject} · ")
                append(if (m.grade.isBlank()) "" else "${m.grade} · ")
                append("第 ${m.no} 题")
                append("   ")
                append(m.status)
            }
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(
                ContextCompat.getColor(
                    this@HomeworkActivity,
                    if (m.status == "未答") R.color.light_text_dim else R.color.light_accent
                )
            )
        }
        val question = TextView(this).apply {
            text = m.question
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text))
            setPadding(0, dp(6f), 0, 0)
        }
        val answer = TextView(this).apply {
            text = "孩子写的：" + m.answer.ifBlank { "（空着）" }
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text_dim))
            setPadding(0, dp(4f), 0, 0)
        }
        val analysis = TextView(this).apply {
            text = "分析：" + m.analysis
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text))
            setPadding(0, dp(6f), 0, 0)
        }
        wrap.addView(head)
        wrap.addView(question)
        wrap.addView(answer)
        wrap.addView(analysis)
        wrap.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(8f)) }
        return wrap
    }

    private fun hintText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(ContextCompat.getColor(this@HomeworkActivity, R.color.light_text_dim))
        setPadding(dp(4f), dp(6f), dp(4f), dp(10f))
    }

    companion object {
        private const val REQ_CAMERA = 3101
        private const val REQ_GALLERY = 3102

        private val SUBJECTS = listOf("语文", "数学", "英语", "物理", "化学", "生物", "历史", "地理", "道德与法治")
        private val GRADES = listOf(
            "一年级", "二年级", "三年级", "四年级", "五年级", "六年级",
            "七年级", "八年级", "九年级", "高一", "高二", "高三"
        )
    }
}


