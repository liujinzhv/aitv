package com.aitv.launcher.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aitv.launcher.Prefs
import com.aitv.launcher.BuildConfig
import com.aitv.launcher.R
import com.aitv.launcher.ai.AiClient
import com.aitv.launcher.boot.BootDirect
import com.aitv.launcher.databinding.ActivitySettingsBinding
import com.aitv.launcher.databinding.ItemSettingBinding
import com.aitv.launcher.growth.QuizStore
import com.aitv.launcher.lock.KioskController
import com.aitv.launcher.lock.LockAccessibilityService
import com.aitv.launcher.lock.LockController
import com.aitv.launcher.lock.LockState
import com.aitv.launcher.lock.QuestionBank
import com.aitv.launcher.media.ImageLoader
import com.aitv.launcher.media.LiveRepo
import com.aitv.launcher.media.M3uRepo
import com.aitv.launcher.media.MediaScanner
import com.aitv.launcher.media.VideoScraper
import com.aitv.launcher.update.UpdateDownloader
import com.aitv.launcher.update.UpdatePrompt
import com.aitv.launcher.util.Async
import com.aitv.launcher.util.SystemWallpaper
import com.aitv.launcher.util.WallpaperStore
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.formatSize
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.toast
import com.aitv.launcher.weather.WeatherRepo
import com.aitv.launcher.voice.Speaker
import com.aitv.launcher.voice.WakeService
import com.aitv.launcher.web.BookmarkRepo
import java.util.Locale

class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var scanDialog: AlertDialog? = null
    private var scanning = false
    private var refreshingLive = false
    private val wallpaperRequest = 3001
    private val videoWallpaperRequest = 3002

    private companion object {
        const val REQUEST_MIC = 3101
    }

    /** 二级设置：当前打开的分组；null 表示停在分组首页 */
    private var activeSection: Section? = null
    /** 正在遍历 addRow 做计数，不真正往界面加行 */
    private var counting = false
    private var counted = 0
    /** addRow 时用来标记这一行属于哪个分组 */
    private var currentSection: Section = Section.WEATHER
    /** 刚从哪个分组退回来，回分组首页时把焦点放回这一行 */
    private var lastSection: Section? = null
    /** 重建列表后要恢复焦点的行号（0 表示第一行，0 也是默认） */
    private var focusIndex: Int = 0

    private enum class Section(val title: String, val desc: String) {
        WEATHER("天气与定位", "自动定位或手动填城市与经纬度，桌面右上角天气跟着变"),
        AI("大模型", "OpenAI 兼容接口的地址、模型名与 API Key，Key 只显示打码结果"),
        VOICE("小智语音", "常驻唤醒、语音播报与大模型理解；唤醒词固定「小智小智」"),
        MEDIA("媒体与目录", "音乐 / 视频 / 相册目录、手机上传端口与影视海报刮削"),
        LIVE("电视直播", "填 m3u / m3u8 源地址，解析后按央视、卫视、地方分组展示"),
        HOME("桌面与壁纸", "空闲相册轮播、桌面壁纸、全部应用列数与开机进入桌面"),
        LOCK("智慧锁屏与儿童", "答题锁屏开关、时长、难度、家长密码与全系统守护"),
        MISC("维护与关于", "媒体库重建、刮削缓存、网页浏览器、应用更新与版本信息")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        // 只有「智慧锁屏与儿童」分组要家长密码，其他分组直接进
        binding.settingRows.visibility = View.VISIBLE
        buildRows()
        binding.settingRows.post { binding.settingRows.getChildAt(0)?.requestFocus() }
    }

    /** 进「智慧锁屏与儿童」前校验家长密码；取消就停在分组首页 */
    private fun openLockSection(section: Section) {
        if (Prefs.lockPin.isBlank()) Prefs.lockPin = "1234"
        PinGateDialog(
            this,
            onSuccess = {
                lastSection = section
                activeSection = section
                focusIndex = 0
                buildRows()
            },
            onCancel = {
                buildRows()
                binding.settingRows.post { focusChild(section.ordinal) }
            },
            subtitleText = "请输入 4 位家长密码，验证后才能修改锁屏与儿童设置",
            cancelText = "取消"
        ).show()
    }

    override fun onResume() {
        super.onResume()
        // 从“安装未知应用”设置页返回后继续安装，避免用户还要再点一次
        if (binding.settingRows.visibility == View.VISIBLE) {
            if (!UpdateDownloader.checkInstallResult(this)) {
                UpdateDownloader.installIfReady(this)
            }
        }
    }

    @Deprecated("Deprecated in API 30, TV 兼容旧回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if ((requestCode == wallpaperRequest || requestCode == videoWallpaperRequest) &&
            resultCode == RESULT_OK
        ) {
            buildRows()
            focusWallpaperRow()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (granted) {
            Prefs.voiceWakeEnabled = true
            WakeService.start(this)
            toast("小智在听了，说「${com.aitv.launcher.voice.VoiceCommand.WAKE_WORD}」唤醒")
        } else {
            toast("没给麦克风权限，小智无法常驻唤醒，可以用遥控器语音键")
        }
        buildRows()
    }

    /** 重建行后焦点会丢，把焦点送回「桌面壁纸」。 */
    private fun focusWallpaperRow() {
        binding.settingRows.postDelayed({
            val after = if (WallpaperStore.has(this)) 7 else 6
            val index = binding.settingRows.childCount - after
            if (index >= 0) binding.settingRows.getChildAt(index)?.requestFocus()
        }, 120)
    }

    override fun onBackPressed() {
        // 二级页面按返回先回分组首页，停在首页才退出设置
        if (activeSection != null) {
            lastSection = activeSection
            activeSection = null
            focusIndex = lastSection?.ordinal ?: 0
            buildRows()
            return
        }
        super.onBackPressed()
    }

    private fun buildRows() {
        binding.settingRows.removeAllViews()
        val section = activeSection
        if (section == null) {
            binding.settingsTitle.text = "设置"
            binding.settingsSubtitle.text = "全部保存在本机，修改后立即生效；先选一个分组，再进去改具体项"
            buildSectionCards()
            binding.settingRows.post { focusChild(focusIndex) }
            return
        }
        binding.settingsTitle.text = section.title
        binding.settingsSubtitle.text = section.desc + "　·　返回键回到分组"
        buildAllRows()
        binding.settingRows.post { focusChild(focusIndex) }
    }

    /** 重建列表后把焦点放回原来那一行，遥控器不会每次跳回第一行 */
    private fun focusChild(index: Int) {
        val child = binding.settingRows.getChildAt(index.coerceAtLeast(0))
            ?: binding.settingRows.getChildAt(0)
        child?.requestFocus()
    }

    /** 分组首页：只列出 7 个分组，右侧显示每组的项数 */
    private fun buildSectionCards() {
        Section.values().forEach { section ->
            val count = countRows(section)
            val view = layoutInflater.inflate(R.layout.item_setting, binding.settingRows, false)
            val row = ItemSettingBinding.bind(view)
            row.settingTitle.text = section.title
            row.settingDesc.text = section.desc
            row.settingValue.text = "$count 项"
            view.focusScale(1.02f, 6f)
            view.setOnClickListener {
                if (section == Section.LOCK) {
                    openLockSection(section)
                    return@setOnClickListener
                }
                lastSection = section
                activeSection = section
                focusIndex = 0
                buildRows()
            }
            // 用布局里声明的 78dp 行高
            binding.settingRows.addView(view)
        }
    }

    /** 借用同一套 addRow 逻辑数出某个分组有几项，不产生视图 */
    private fun countRows(section: Section): Int {
        val previousActive = activeSection
        activeSection = section
        counting = true
        counted = 0
        buildAllRows()
        counting = false
        activeSection = previousActive
        return counted
    }

    /** 所有分组的行都在这里声明；addRow 会按 currentSection 过滤，只显示当前分组 */
    private fun buildAllRows() {
        currentSection = Section.WEATHER
        addRow(
            "天气定位",
            "开启后按系统定位 / IP 自动确定城市，关闭后使用下方手动城市与坐标",
            if (Prefs.autoLocation) "自动定位" else "手动城市"
        ) {
            Prefs.autoLocation = !Prefs.autoLocation
            if (Prefs.autoLocation) {
                Prefs.locationAt = 0L
                WeatherRepo.refresh(this, forceLocate = true) { info ->
                    runOnUiThread {
                        toast(if (info != null) "已定位到 ${Prefs.city}" else "定位失败，保留手动设置")
                        buildRows()
                    }
                }
            } else {
                toast("已切换为手动城市")
                buildRows()
            }
        }
        addRow("重新定位", "立即按当前位置更新城市与天气", "立即执行") {
            Prefs.autoLocation = true
            WeatherRepo.refresh(this, forceLocate = true) { info ->
                runOnUiThread {
                    MediaScanner.invalidate()
                    toast(if (info != null) "已定位到 ${Prefs.city}，天气 ${info.temp}°" else "定位失败，请检查网络")
                    buildRows()
                }
            }
        }
        addRow("天气城市", "桌面右上角显示的城市名；手动修改会关闭自动定位", Prefs.city) {
            edit("天气城市", Prefs.city) { value ->
                if (value.isNotBlank()) {
                    Prefs.city = value
                    Prefs.autoLocation = false
                }
                buildRows()
            }
        }
        addRow("纬度", "Open-Meteo 定位参数，西安约 34.3416", String.format(Locale.US, "%.4f", Prefs.latitude)) {
            edit("纬度", Prefs.latitude.toString(), numeric = true) { value ->
                value.toDoubleOrNull()?.let {
                    Prefs.latitude = it.coerceIn(-90.0, 90.0)
                    Prefs.autoLocation = false
                }
                buildRows()
            }
        }
        addRow("经度", "西安约 108.9398", String.format(Locale.US, "%.4f", Prefs.longitude)) {
            edit("经度", Prefs.longitude.toString(), numeric = true) { value ->
                value.toDoubleOrNull()?.let {
                    Prefs.longitude = it.coerceIn(-180.0, 180.0)
                    Prefs.autoLocation = false
                }
                buildRows()
            }
        }
        currentSection = Section.MEDIA
        addRow(
            "TMDB API Key",
            "留空则只用本地 NFO / 文件名解析；有 Key 时自动抓海报和简介",
            Prefs.tmdbKey.ifBlank { "未配置" }
        ) {
            edit("TMDB API Key", Prefs.tmdbKey) { value ->
                Prefs.tmdbKey = value
                buildRows()
            }
        }
        currentSection = Section.AI
        addRow(
            "大模型服务地址",
            "默认指向本机 Ollama（电脑和电视在同一个局域网）；" +
                "换成别的服务填 https://xxx/v1 或 https://xxx 均可，自动补 /chat/completions",
            Prefs.aiBaseUrl.ifBlank { "未配置" }
        ) {
            edit("大模型服务地址", Prefs.aiBaseUrl) { value ->
                Prefs.aiBaseUrl = value
                buildRows()
            }
        }
        addRow(
            "大模型名称",
            "默认是电脑上 Ollama 拉下来的模型；换服务时填接口里的 model 字段",
            Prefs.aiModel.ifBlank { "未配置" }
        ) {
            edit("大模型名称", Prefs.aiModel) { value ->
                Prefs.aiModel = value
                buildRows()
            }
        }
        addRow(
            "大模型 API Key",
            "本机 Ollama 不需要 Key，留空即可；换云端服务时再填，只在本机保存、界面显示打码结果",
            if (Prefs.maskedAiKey() == "未配置") "不需要（本机 Ollama 免 Key）" else Prefs.maskedAiKey()
        ) {
            edit(
                "大模型 API Key",
                "",
                secret = true,
                hint = "当前：" + Prefs.maskedAiKey() + "，输入新 Key 覆盖"
            ) { value ->
                if (value.isNotBlank()) {
                    Prefs.aiApiKey = value
                    toast("Key 已保存，界面只显示首尾各 4 位")
                }
                buildRows()
            }
        }
        addRow(
            "测试大模型连接",
            "发一句「你好」验证地址、模型名和 Key；失败会显示服务返回的状态码",
            if (AiClient.isConfigured()) "已配置，可测试" else "未配置"
        ) {
            if (!AiClient.isConfigured()) {
                toast("先把地址、模型名和 Key 填完")
                return@addRow
            }
            toast("正在连接 ${AiClient.endpoint()} …")
            Thread {
                AiClient.test { ok, message ->
                    runOnUiThread { toast(message) }
                }
            }.start()
        }
        currentSection = Section.VOICE
        addRow(
            "常驻唤醒",
            "开着时后台一直听唤醒词「小智小智」，听到就弹出语音面板；关掉后仍可用遥控器语音键唤起",
            if (Prefs.voiceWakeEnabled) "已开启" else "已关闭"
        ) {
            if (Prefs.voiceWakeEnabled) {
                Prefs.voiceWakeEnabled = false
                WakeService.stop(this)
                toast("小智先休息了")
                buildRows()
                return@addRow
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
                return@addRow
            }
            Prefs.voiceWakeEnabled = true
            WakeService.start(this)
            toast("小智在听了，说「${com.aitv.launcher.voice.VoiceCommand.WAKE_WORD}」唤醒")
            buildRows()
        }
        addRow(
            "大模型理解语音",
            "换台、音量、打开页面这类常用指令走本地规则，立刻执行；" +
                "本地听不出来时，把整句话交给上面配置的大模型解析，能听懂「放点周杰伦」「我困了想睡觉」这种说法",
            when {
                !AiClient.isConfigured() -> "大模型未配置"
                Prefs.voiceAiEnabled -> "已开启"
                else -> "已关闭"
            }
        ) {
            if (!AiClient.isConfigured()) {
                toast("先把上面的大模型地址、名称和 Key 填完")
                return@addRow
            }
            Prefs.voiceAiEnabled = !Prefs.voiceAiEnabled
            toast(if (Prefs.voiceAiEnabled) "已开启，听不懂的话会交给大模型" else "已关闭，只用本地规则")
            buildRows()
        }
        addRow(
            "语音播报",
            "执行结果用系统 TTS 念出来；电视没有中文语音引擎时只显示文字",
            if (Prefs.voiceTtsEnabled) "已开启" else "已关闭"
        ) {
            Prefs.voiceTtsEnabled = !Prefs.voiceTtsEnabled
            if (Prefs.voiceTtsEnabled) {
                Speaker.speak("好的")
                toast("语音播报已开启")
            } else {
                toast("语音播报已关闭")
            }
            buildRows()
        }
        addRow("说一句试试", "打开小智面板，直接说「打开直播」「下一台」「音量加」", "立即打开") {
            VoiceActivity.open(this)
        }
        addRow(
            "用文字试指令",
            "不走麦克风，直接把一句话当识别结果执行，方便排查指令有没有被听懂",
            "输入文字"
        ) {
            edit("输入一句话", "") { value ->
                if (value.isNotBlank()) VoiceActivity.openWithText(this, value)
            }
        }
        currentSection = Section.MEDIA
        addRow("音乐目录", "多个目录用 ; 分隔，留空自动扫描所有存储卷", Prefs.musicDirs.ifBlank { "自动" }) {
            edit("音乐目录", Prefs.musicDirs) { value ->
                Prefs.musicDirs = value
                MediaScanner.invalidate()
                buildRows()
                startScanDialog()
            }
        }
        addRow("视频目录", "多个目录用 ; 分隔，留空自动扫描", Prefs.videoDirs.ifBlank { "自动" }) {
            edit("视频目录", Prefs.videoDirs) { value ->
                Prefs.videoDirs = value
                MediaScanner.invalidate()
                buildRows()
                startScanDialog()
            }
        }
        currentSection = Section.LIVE
        addRow(
            "直播源",
            "一行一个 m3u / m3u8 地址或本地路径；Download 目录的 .m3u 也会自动识别",
            if (M3uRepo.sources().isEmpty()) "未配置" else "${M3uRepo.sources().size} 个源"
        ) {
            edit("直播源", Prefs.liveSources, multiline = true) { value ->
                Prefs.liveSources = value
                // 新源生效前先删旧频道和旧台标，避免新旧混在一起占空间
                LiveRepo.resetForNewSource()
                buildRows()
                refreshLiveChannels()
            }
        }
        addRow(
            "刷新直播频道",
            "重新解析全部直播源，并把频道写入 SQLite；失败时保留上一次可用频道",
            if (LiveRepo.cached().isEmpty()) "暂无频道" else "${LiveRepo.cached().size} 个频道"
        ) {
            refreshLiveChannels()
        }
        currentSection = Section.MEDIA
        addRow("相册 / 上传目录", "手机上传照片会存到该目录；留空自动选 U 盘 Photos", Prefs.photoDir.ifBlank { "自动（U 盘 Photos）" }) {
            edit("相册 / 上传目录", Prefs.photoDir) { value ->
                Prefs.photoDir = value
                MediaScanner.invalidate()
                buildRows()
                startScanDialog()
            }
        }
        addRow("上传端口", "手机访问 http://电视IP:端口", Prefs.uploadPort.toString()) {
            edit("上传端口", Prefs.uploadPort.toString(), numeric = true) { value ->
                value.toIntOrNull()?.let { Prefs.uploadPort = it.coerceIn(1024, 65535) }
                buildRows()
            }
        }
        currentSection = Section.HOME
        addRow(
            "空闲播放相册",
            "首页无操作到设定时间后自动全屏轮播相册，按任意键返回主页；智慧锁屏开启时不触发",
            if (Prefs.idlePlayEnabled) "已开启" else "已关闭"
        ) {
            Prefs.idlePlayEnabled = !Prefs.idlePlayEnabled
            toast(if (Prefs.idlePlayEnabled) "空闲相册轮播已开启" else "空闲相册轮播已关闭")
            buildRows()
        }
        addRow(
            "空闲多久开始播放",
            "从最后一次按键或触摸算起，建议 3-10 分钟",
            "${Prefs.idlePlayMinutes} 分钟"
        ) {
            val options = arrayOf(1, 3, 5, 10, 20, 30)
            AlertDialog.Builder(this)
                .setTitle("空闲多久开始播放相册")
                .setItems(options.map { "$it 分钟" }.toTypedArray()) { _, which ->
                    Prefs.idlePlayMinutes = options[which]
                    buildRows()
                }
                .show()
        }
        addRow(
            "每张照片停留",
            "轮播时单张照片的停留时长，切换动画会自动轮换淡入、推入、放大、翻页",
            "${Prefs.idleSlideSeconds} 秒"
        ) {
            val options = arrayOf(5, 8, 12, 20, 30)
            AlertDialog.Builder(this)
                .setTitle("每张照片停留时长")
                .setItems(options.map { "$it 秒" }.toTypedArray()) { _, which ->
                    Prefs.idleSlideSeconds = options[which]
                    buildRows()
                }
                .show()
        }
        val homeRole = supportsHomeRole()
        val bootDirect = BootDirect.supported(this)
        addRow(
            "开机进入 智慧家庭TV",
            when {
                bootDirect && BootDirect.isSet(this) ->
                    "已写入电视的开机直达：下次开机直接进入本桌面，不再停在电视自带桌面"
                bootDirect ->
                    "本机支持开机直达，但电视系统不允许应用自行改这项，需要时用 adb 写入（已记录）"
                homeRole ->
                    "开机后自动回到 智慧家庭TV；若被系统桌面接管，可在桌面选择框中选择 智慧家庭TV"
                else ->
                    "当前安装包未声明为桌面候选，开机后由系统桌面接管；可从全部应用手动打开 智慧家庭TV"
            },
            when {
                bootDirect && BootDirect.isSet(this) -> "已设置"
                bootDirect -> "去设置"
                isDefaultHome() -> "已设为默认桌面"
                homeRole -> "去设置"
                else -> "不可设为桌面"
            }
        ) {
            when {
                bootDirect && BootDirect.isSet(this) -> {
                    AlertDialog.Builder(this)
                        .setTitle("开机直达已设置")
                        .setMessage(
                            "电视开机后会直接进入 智慧家庭TV，不再停在电视自带桌面。\n\n" +
                                "这套开机直达是电视系统自己的配置，第三方应用只能查看不能改；" +
                                "要取消时，在电脑上执行：\n" +
                                "adb shell settings put system boot_app_componentname \"\""
                        )
                        .setPositiveButton("知道了", null)
                        .show()
                }
                bootDirect && !BootDirect.canWrite(this) -> {
                    BootDirect.requestWriteSettings(this)
                    toast("请先打开「允许修改系统设置」，返回后再点一次本项")
                }
                bootDirect -> {
                    if (BootDirect.set(this)) {
                        toast("已设置：下次开机直接进入 智慧家庭TV")
                    } else {
                        toast("电视系统不允许应用改这项，需要用电脑执行 adb 命令设置")
                    }
                    buildRows()
                }
                homeRole -> openHomePicker()
                else -> explainHomeUnavailable()
            }
        }
        currentSection = Section.LOCK
        addRow(
            "智慧锁屏",
            "开启后，智慧家庭TV 闲置到设定时间会自动全屏出题；答对才能回到桌面",
            if (Prefs.lockEnabled) "已开启" else "已关闭"
        ) {
            Prefs.lockEnabled = !Prefs.lockEnabled
            if (Prefs.lockEnabled && Prefs.lockPin.isBlank()) Prefs.lockPin = "1234"
            if (!Prefs.lockEnabled) {
                LockState.locked = false
                KioskController.stopLock(this)
            }
            LockController.touch()
            toast(
                when {
                    !Prefs.lockEnabled -> "智慧锁屏已关闭"
                    LockAccessibilityService.isEnabled(this) -> "智慧锁屏已开启 · 全系统守护生效"
                    else -> "智慧锁屏已开启；如需按 Home 也锁，请开启全系统守护"
                }
            )
            buildRows()
        }
        addRow(
            "开机自动锁定",
            "电视开机后立即进入答题锁屏；关闭后开机直接进入 智慧家庭TV 桌面",
            if (Prefs.lockOnBoot) "已开启" else "已关闭"
        ) {
            Prefs.lockOnBoot = !Prefs.lockOnBoot
            buildRows()
        }
        addRow(
            "全系统锁屏守护",
            "锁定时拦截 Home / 最近任务，切到其他应用会自动重新盖上答题页",
            if (LockAccessibilityService.isEnabled(this)) "已启用" else "未启用"
        ) {
            val ready = LockAccessibilityService.isEnabled(this)
            val message = if (ready) {
                "已启用全系统锁屏守护。\n\n" +
                    "智慧锁屏处于锁定状态时：\n" +
                    "· 按 Home、最近任务无法离开；\n" +
                    "· 切换到其他应用会被重新盖上答题页。\n\n" +
                    "服务不读取屏幕内容，也不模拟点击；只在锁定时拦截 Home/最近任务。"
            } else {
                "未启用全系统锁屏守护，按 Home 仍可能回到 TCL 桌面。\n\n" +
                    "请在电视「设置 → 无障碍」中打开「智慧家庭TV」；\n" +
                    "也可以把下面的服务追加到系统无障碍列表：\n\n" +
                    "$packageName/com.aitv.launcher.lock.LockAccessibilityService\n\n" +
                    "启用后无需重启，锁定时自动生效。"
            }
            AlertDialog.Builder(this)
                .setTitle(if (ready) "全系统守护已启用" else "全系统守护未启用")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show()
        }
        addRow(
            "自动锁屏时间",
            "只在 智慧家庭TV 前台时计时；关掉则只能从下方「立即锁定」手动触发",
            lockTimeoutLabel()
        ) {
            val labels = arrayOf("关闭自动锁屏", "1 分钟", "5 分钟", "10 分钟", "15 分钟", "30 分钟", "1 小时", "2 小时")
            val values = intArrayOf(0, 1, 5, 10, 15, 30, 60, 120)
            choose("自动锁屏时间", labels, values.indexOf(Prefs.lockTimeoutMinutes)) { index ->
                Prefs.lockTimeoutMinutes = values[index]
                LockController.touch()
                buildRows()
            }
        }
        // 解锁难度：默认跟着孩子年级走（多个孩子取最大的那个），也能手动指定
        val kidsGrades = QuizStore.lockGradeOptions()
        val followLabel = "跟随孩子年级（${QuizStore.lockGrade()}）"
        addRow(
            "解锁难度",
            if (kidsGrades.isEmpty()) {
                "孩子年级在「成长 - 家长设置」里设置；设好后这里会自动跟着走"
            } else {
                "默认取最大的年级：${kidsGrades.joinToString(" / ")}"
            },
            Prefs.lockDifficulty.ifBlank { followLabel }
        ) {
            val pooled = ArrayList<String>()
            pooled.add(if (kidsGrades.isEmpty()) "跟随孩子年级" else followLabel)
            pooled.addAll(kidsGrades)
            if (Prefs.lockDifficulty.isNotBlank() && Prefs.lockDifficulty !in kidsGrades) {
                pooled.add(Prefs.lockDifficulty)
            }
            val labels = pooled.toTypedArray()
            val selected = if (Prefs.lockDifficulty.isBlank()) 0
            else labels.indexOf(Prefs.lockDifficulty).takeIf { it >= 0 } ?: 0
            choose("选择解锁难度", labels, selected) { index ->
                Prefs.lockDifficulty = if (index == 0) "" else labels[index]
                buildRows()
            }
        }
        addRow(
            "家长密码",
            "4 位数字，用于孩子答不出题时直接解锁；默认 1234",
            Prefs.lockPin.ifBlank { "未设置" }
        ) {
            edit("家长密码", Prefs.lockPin, numeric = true) { value ->
                if (value.matches(Regex("\\d{4}"))) {
                    Prefs.lockPin = value
                    toast("家长密码已更新")
                } else {
                    toast("请输入 4 位数字")
                }
                buildRows()
            }
        }
        addRow(
            "立即锁定",
            "先体验一次答题解锁，不会影响当前设置",
            "测试锁屏"
        ) {
            if (!Prefs.lockEnabled) {
                toast("请先开启智慧锁屏")
            } else {
                startActivity(Intent(this, LockScreenActivity::class.java))
            }
        }
        addRow(
            "锁屏题库",
            "离线题目，覆盖学前到高三；含文字、图片、视频题",
            "查看来源"
        ) {
            val count = QuestionBank.count()
            AlertDialog.Builder(this)
                .setTitle("锁屏题库 $count 题")
                .setMessage(
                    "CMATH · MIT 许可\n" +
                        "小学 1–6 年级数学，带标准答案，可填空或四选一。\n\n" +
                        "C-Eval · CC BY-NC-SA 4.0\n" +
                        "初中 / 高中学科选择题，覆盖数学、物理、化学、生物、语文、历史、地理、政治。\n\n" +
                        "学前、小班、中班、大班为内置自编启蒙题；图片题与视频题为自制素材，随 APK 离线打包。\n\n" +
                        "用途说明：仅用于家庭非商业场景。题目版权归原作者，若需公开分发请先核对上游许可证。"
                )
                .setPositiveButton("知道了", null)
                .show()
        }
        currentSection = Section.HOME
        val wallpaperKind = WallpaperStore.kind(this)
        val hasLocalWallpaper = wallpaperKind != WallpaperStore.Kind.NONE
        addRow(
            "桌面壁纸",
            "从相册选图片，或从影视库选视频；视频静音循环播放，应用内保存，不依赖电视系统壁纸服务",
            when (wallpaperKind) {
                WallpaperStore.Kind.IMAGE -> "图片壁纸 · 去更换"
                WallpaperStore.Kind.VIDEO -> "视频壁纸 · 循环播放 · 去更换"
                WallpaperStore.Kind.NONE -> {
                    val sysActive = SystemWallpaper.hasWallpaper(this) &&
                        (!isPhonePortrait || Prefs.useSystemWallpaper)
                    if (sysActive) "${SystemWallpaper.label(this)} · 去更换" else "未设置 · 去选择"
                }
            }
        ) {
            val choices = arrayOf(
                "选择图片壁纸（相册）",
                "选择视频壁纸（影视库）",
                "使用系统壁纸（跟随电视桌面）"
            )
            AlertDialog.Builder(this)
                .setTitle("桌面壁纸")
                .setItems(choices) { _, which ->
                    when (which) {
                        0 -> startActivityForResult(
                            Intent(this, GalleryActivity::class.java)
                                .putExtra(GalleryActivity.EXTRA_PICK_WALLPAPER, true),
                            wallpaperRequest
                        )
                        1 -> startActivityForResult(
                            Intent(this, VideoActivity::class.java)
                                .putExtra(VideoActivity.EXTRA_PICK_WALLPAPER, true),
                            videoWallpaperRequest
                        )
                        2 -> {
                            // 清掉应用内壁纸，首页重新透出系统桌面壁纸 / 动态壁纸
                            WallpaperStore.clear(this)
                            Prefs.useSystemWallpaper = true
                            val opened = SystemWallpaper.openPicker(this)
                            if (!opened) toast("这台设备没有壁纸选择器，已改为跟随系统壁纸")
                            buildRows()
                            focusWallpaperRow()
                        }
                    }
                }
                .show()
        }
        if (hasLocalWallpaper) {
            addRow("恢复默认壁纸", "删除自定义壁纸，首页回到内置深色背景", "恢复") {
                WallpaperStore.clear(this)
                toast("已恢复默认壁纸")
                buildRows()
                focusWallpaperRow()
            }
        }
        addRow("每行应用数", "4 / 5 / 6 列，影响「全部应用」网格", "${Prefs.columns} 列") {
            edit("每行应用数", Prefs.columns.toString(), numeric = true) { value ->
                value.toIntOrNull()?.let { Prefs.columns = it }
                buildRows()
            }
        }
        currentSection = Section.MISC
        addRow("重新扫描媒体库", "重建 SQLite 索引：新增文件入库，已删除文件出库", "立即执行") {
            startScanDialog()
        }
        addRow("清除刮削缓存", "删除视频元数据、海报与抽帧缩略图；文件索引仍保留", "立即执行") {
            VideoScraper.clearMeta(this)
            VideoScraper.clearArtwork(this)
            ImageLoader.clear()
            MediaScanner.clearScrapedMetadata()
            toast("刮削缓存已清除，下次打开影视页会重新读取可见项")
        }
        addRow(
            "网页浏览器",
            "输入网址、收藏网页、下载直链 / 迅雷链接；收藏会出现在首页应用行",
            if (BookmarkRepo.all().isEmpty()) "打开" else "已收藏 ${BookmarkRepo.all().size} 个"
        ) {
            startActivity(android.content.Intent(this, BrowserActivity::class.java))
        }
        addRow(
            "检查更新",
            "从 Gitee 读取最新发布版本；后台下载 APK，完成后自动拉起安装器",
            "当前 ${BuildConfig.VERSION_NAME}"
        ) {
            UpdatePrompt.manualCheck(this)
        }
        addRow(
            "联系开发",
            "使用中遇到问题、想要新功能，关注抖音账号获取更多帮助",
            "抖音 34627425693"
        ) {
            AlertDialog.Builder(this)
                .setTitle("联系开发")
                .setMessage(
                    "关注抖音账号 34627425693 获取更多帮助。\n\n" +
                        "「维护与关于 → 关于」里有抖音二维码，扫一下就能关注。\n\n" +
                        "遇到问题可以在评论或私信里说清楚：电视型号、当前版本 ${BuildConfig.VERSION_NAME}、" +
                        "以及出现问题的页面和操作步骤，方便定位。"
                )
                .setPositiveButton("知道了", null)
                .show()
        }
        addRow("关于 智慧家庭TV", "Android 8 TV 桌面 · 本地媒体中心", "版本 ${BuildConfig.VERSION_NAME}") {
            // 关于里带一张抖音名片，扫一下就能关注开发者
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                setPadding(dp(22f), dp(14f), dp(22f), dp(6f))
            }
            val card = android.widget.ImageView(this).apply {
                setImageResource(R.drawable.douyin_card)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                contentDescription = "抖音号 34627425693"
            }
            column.addView(
                card,
                LinearLayout.LayoutParams(dp(190f), ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            val message = TextView(this).apply {
                text =
                    "智慧家庭TV ${BuildConfig.VERSION_NAME}\n\n" +
                        "桌面：大时钟 / 农历 / 定位天气 / 功能卡（直播、视频、相册、音乐、成长、应用、设置）\n" +
                        "壁纸：跟随系统桌面壁纸，也可在设置里用图片 / 视频做应用内壁纸\n" +
                        "成长：萌宠家园、开心农场、知识挑战、单词消消乐（小学到大学四段词库 + 错词练习）、使用记录\n" +
                        "智慧锁屏：开关、自动锁屏时间、16 档难度、选择题 / 填空题、家长密码\n" +
                        "音乐：mp3 / flac / wav 扫描 + 自定义歌单 + 随机播放 + LRC 同步\n" +
                        "影视：本地视频海报墙，点击海报直接播放；图片 / 视频缺失时提示重新扫描\n" +
                        "电视直播：读取 m3u / m3u8，按分组展示全部频道，台标本地缓存\n" +
                        "相册：拍摄日期分组 + 手机扫码直传\n" +
                        "全部应用：4 / 5 / 6 列网格，长按可卸载第三方应用\n" +
                        "应用更新：从 Gitee 检查新版本并后台下载\n\n" +
                        "关注抖音账号 34627425693 获取更多帮助\n" +
                        "存储占用：" + formatSize(cacheSize())
                setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
                textSize = 13f
                setPadding(0, dp(10f), 0, 0)
            }
            column.addView(message)
            val scroll = android.widget.ScrollView(this).apply {
                addView(column)
            }
            AlertDialog.Builder(this)
                .setTitle("关于 智慧家庭TV")
                .setView(scroll)
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    /** 全量重建媒体索引：显示“扫描中”模态框，完成后自动关闭并 toast 统计 */
    private fun startScanDialog() {
        if (scanning) return
        scanning = true

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(18f), dp(24f), dp(18f))
        }
        val title = TextView(this).apply {
            text = "正在扫描媒体库"
            setTextColor(ContextCompat.getColor(context, R.color.light_text))
            textSize = 20f
        }
        val message = TextView(this).apply {
            text = "正在准备扫描…"
            setTextColor(ContextCompat.getColor(context, R.color.light_text_dim))
            textSize = 14f
            setPadding(0, dp(8f), 0, dp(12f))
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        content.addView(title)
        content.addView(message)
        content.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4f))
        )

        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setCancelable(false)
            .create()
        scanDialog = dialog
        dialog.show()

        Async.io {
            val result = MediaScanner.scanAll(this, { text ->
                runOnUiThread {
                    if (dialog.isShowing) message.text = text
                }
            }, force = true)
            runOnUiThread {
                scanning = false
                scanDialog?.takeIf { it === dialog }?.dismiss()
                scanDialog = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    result.permissionDenied -> toast("未授予存储权限，无法扫描媒体库")
                    !result.ok -> toast("扫描未完成，请稍后重试")
                    else -> {
                        val seconds = (result.elapsedMs / 1000.0).let {
                            String.format(Locale.US, "%.1f", it)
                        }
                        toast(
                            "扫描完成：音乐 ${result.audio} 首 · 视频 ${result.video} 部 · " +
                                "照片 ${result.photo} 张（${seconds}s）"
                        )
                    }
                }
                buildRows()
            }
        }
    }

    /** 改直播源或手动刷新时，重新解析所有源并写 SQLite；失败保留旧频道 */
    private fun refreshLiveChannels() {
        if (refreshingLive) return
        if (M3uRepo.sources().isEmpty()) {
            toast("还没有配置直播源")
            return
        }
        refreshingLive = true
        toast("正在刷新直播频道…")
        LiveRepo.refreshAll { fresh, count ->
            runOnUiThread {
                refreshingLive = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                toast(
                    if (fresh) "直播频道已刷新：$count 个"
                    else "直播源读取失败，继续使用本地 $count 个频道"
                )
                buildRows()
            }
        }
    }

    override fun onDestroy() {
        scanDialog?.dismiss()
        scanDialog = null
        super.onDestroy()
    }

    private fun isDefaultHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(home, 0) ?: return false
        return resolved.activityInfo?.packageName == packageName
    }

    /** 本安装包是否声明了桌面（CATEGORY_HOME）候选角色。 */
    private fun supportsHomeRole(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.queryIntentActivities(home, 0)
            .any { it.activityInfo?.packageName == packageName }
    }

    private fun explainHomeUnavailable() {
        AlertDialog.Builder(this)
            .setTitle("当前版本不能设为桌面")
            .setMessage(
                "这个安装包没有声明桌面入口（HOME 类别），系统桌面选择框里不会出现 智慧家庭TV，\n" +
                    "开机后会先进入电视自带桌面。\n\n" +
                    "· 开机自启仍由开机广播负责：锁屏开启时先进答题页，解锁后进入 智慧家庭TV；\n" +
                    "· 如需把 智慧家庭TV 设为默认桌面，请安装恢复了桌面类别的电视版安装包。"
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun openHomePicker() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        try {
            // createChooser 会强制弹出桌面选择框，即使电视已经设过默认桌面。
            startActivity(
                Intent.createChooser(home, "选择默认桌面")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            try {
                startActivity(
                    Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (t2: Throwable) {
                toast("请到电视「设置 → 应用 → 默认应用」中把 智慧家庭TV 设为桌面")
            }
        }
    }

    private fun lockTimeoutLabel(): String = when (Prefs.lockTimeoutMinutes) {
        0 -> "不自动锁"
        1 -> "1 分钟"
        5 -> "5 分钟"
        10 -> "10 分钟"
        15 -> "15 分钟"
        30 -> "30 分钟"
        60 -> "1 小时"
        else -> "2 小时"
    }

    private fun choose(
        title: String,
        labels: Array<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addRow(title: String, desc: String, value: String, onClick: () -> Unit) {
        if (activeSection != currentSection) return
        if (counting) {
            counted++
            return
        }
        val view = layoutInflater.inflate(R.layout.item_setting, binding.settingRows, false)
        val row = ItemSettingBinding.bind(view)
        row.settingTitle.text = title
        row.settingDesc.text = desc
        row.settingValue.text = value
        view.focusScale(1.02f, 6f)
        val index = binding.settingRows.childCount
        view.setOnClickListener {
            focusIndex = index
            onClick()
        }
        // 用布局里声明的 78dp 行高，避免被 WRAP_CONTENT 压成贴字的一条
        binding.settingRows.addView(view)
    }

    private fun edit(
        title: String,
        initial: String,
        numeric: Boolean = false,
        multiline: Boolean = false,
        secret: Boolean = false,
        hint: String? = null,
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            setText(initial)
            setSelection(text.length)
            setTextColor(ContextCompat.getColor(context, R.color.light_text))
            setHintTextColor(Color.GRAY)
            hint?.let { this.hint = it }
            if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    InputType.TYPE_NUMBER_FLAG_SIGNED
            }
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 4
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
            }
            if (secret) {
                // 输入过程也打码，避免旁边的人直接看到 Key
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            }
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(24f), dp(8f), dp(24f), 0)
        }
        container.addView(
            input,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("保存") { _, _ -> onSave(input.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun cacheSize(): Long {
        fun sizeOf(dir: java.io.File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return sizeOf(java.io.File(filesDir, "thumbs")) +
            sizeOf(java.io.File(filesDir, "artwork")) +
            sizeOf(java.io.File(filesDir, "lyrics")) +
            sizeOf(java.io.File(filesDir, "meta"))
    }
}

