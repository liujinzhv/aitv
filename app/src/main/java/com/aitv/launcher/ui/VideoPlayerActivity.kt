package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.flv.FlvExtractor
import com.aitv.launcher.databinding.ActivityVideoPlayerBinding
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import java.io.File
import java.util.concurrent.TimeUnit

class VideoPlayerActivity : BaseActivity() {

    private lateinit var binding: ActivityVideoPlayerBinding
    private var player: ExoPlayer? = null
    private var streamUrl: String? = null
    private var localFile: File? = null
    private var isLiveMode = false
    private var controllerKeySwallowed = false
    private var isVodClip = false
    private lateinit var httpClient: okhttp3.OkHttpClient

    /** 探测专用短超时客户端：死源最多等 6 秒，不能像播放那样等 20 秒 */
    private val probeClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
    private lateinit var dataSourceFactory: OkHttpDataSource.Factory
    private lateinit var playbackSourceFactory: DataSource.Factory
    private var resolvedUrl: String? = null
    private var resolvedMime: String? = null
    private var resolveDone = false
    private var resolving = false
    private var webMode = false

    /** 本地文件已经不存在：弹过「资源已过期」，别再让 onStart 重建播放器 */
    private var missingResource = false

    private var retryCount = 0
    private var readyAt = 0L
    private var resumePositionMs = 0L
    private var triedCompatDecode = false
    private var handedToSystemPlayer = false
    private val handler = Handler(Looper.getMainLooper())
    private val retryRunnable = Runnable { startPlayback() }
    /** 缓冲提示延迟弹出，避免直播源轻微抖动时提示一闪一闪 */
    private val loadingShowRunnable = Runnable {
        showLoading(if (readyAt > 0) "正在缓冲…" else "正在加载…")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 播放页跟随重力感应：竖着看竖屏，手机转过去就自动横屏铺满
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        keepScreenOn()

        streamUrl = intent.getStringExtra(EXTRA_URL)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        isLiveMode = intent.getBooleanExtra(EXTRA_LIVE, false)

        val file = if (streamUrl == null) File(path) else null
        localFile = file
        isVodClip = streamUrl?.let { isMp4(it) } == true
        if (file != null && !file.exists()) {
            // 索引里还留着，文件已经被删了：提示并重新扫描，不要拿不存在的文件去起播放器
            missingResource = true
            MediaMissing.show(this, "视频") { if (!isFinishing) finish() }
            return
        }

        // 电视上的 HLS 源对 UA / 重定向比较敏感，统一走 OkHttp 并伪装成浏览器
        httpClient = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
        dataSourceFactory = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(BROWSER_UA)
        // 本地 file:// / content:// 必须交给 DefaultDataSource，直连 OkHttp 会报 Malformed URL
        playbackSourceFactory = DefaultDataSource.Factory(this, dataSourceFactory)
        buildPlayer(compatDecode = false)
        startPlayback()
    }

    private fun buildPlayer(compatDecode: Boolean) {
        // 默认优先硬件解码并开回退；兼容模式改用同步 MediaCodec，避开个别电视芯片的异步解码问题
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        if (compatDecode) {
            renderers.forceDisableMediaCodecAsynchronousQueueing()
        }
        val exo = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(playbackSourceFactory))
            .build()
        player = exo
        binding.playerView.player = exo
        binding.playerView.controllerShowTimeoutMs = CONTROLLER_TIMEOUT_MS
        // 开始播放时不自动弹出操作按钮：本地视频要用户按键才出，直播整场都不出
        binding.playerView.setControllerAutoShow(false)
        binding.playerView.useController = !isLiveMode
        exo.addListener(playerListener)
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "player error ${error.errorCodeName}", error)
            handlePlayerError(error)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            handlePlaybackState(playbackState)
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        // 解码类错误：本地视频 / 点播 mp4 先用兼容解码重试一次
        val canRetryCompat = isDecodeError(error) && !triedCompatDecode &&
            (localFile != null || (isLiveMode && isVodClip))
        if (canRetryCompat) {
            triedCompatDecode = true
            retryWithCompatDecode()
            return
        }
        if (!isLiveMode) {
            val file = localFile
            if (file != null) {
                if (!file.exists()) {
                    // 播到一半文件被删 / 存储掉线：提示并重新扫描
                    missingResource = true
                    player?.stop()
                    MediaMissing.show(this, "视频") { if (!isFinishing) finish() }
                    return
                }
                handOffToSystemPlayer("内置解码器不支持这个视频（${error.errorCodeName}）")
                return
            }
            showStatus("无法播放（${error.errorCodeName}）\n该格式可能不被内置播放器支持，可返回影视库换一个视频")
            return
        }
        if (isVodClip) {
            showStatus("点播视频播放失败（${error.errorCodeName}）\n按返回键换一个频道")
            return
        }
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
            showStatus(
                if (isFlvStream()) "这个 FLV 的编码内置播放器不支持（需 H.264/AAC）\n按返回键换台"
                else "直播源格式无法解析\n按返回键换台"
            )
            return
        }
        if (retryCount >= MAX_RETRY) {
            // 不再弹整屏「连接中断」界面，只在画面下方留一行提示
            showLoading("直播源连接失败，按返回键换台")
            return
        }
        scheduleRetry()
    }

    private fun handlePlaybackState(playbackState: Int) {
        val exo = player ?: return
        when (playbackState) {
            Player.STATE_READY -> {
                binding.errorText.visibility = View.GONE
                handler.removeCallbacks(loadingShowRunnable)
                hideLoading()
                readyAt = SystemClock.elapsedRealtime()
                if (!isLiveMode && binding.playerView.controllerShowTimeoutMs == 0) {
                    // 从「播完」状态重新播放：回到默认隐藏、超时自动收起的表现
                    binding.playerView.controllerShowTimeoutMs = CONTROLLER_TIMEOUT_MS
                    binding.playerView.hideController()
                }
                // 直播源里常混入有限时长的 HLS 点播片段，播完不要按直播反复重连
                if (isLiveMode && !isVodClip && !exo.isCurrentMediaItemLive) {
                    isVodClip = true
                }
            }

            Player.STATE_BUFFERING -> {
                if (!webMode) {
                    handler.removeCallbacks(loadingShowRunnable)
                    // 已经在播（readyAt>0）时多等一会儿，缓冲能自己恢复就不必提示
                    handler.postDelayed(loadingShowRunnable, if (readyAt > 0) 1500L else 400L)
                }
            }

            Player.STATE_ENDED -> {
                handler.removeCallbacks(loadingShowRunnable)
                hideLoading()
                if (!isLiveMode) {
                    // 本地视频播完才把进度条和按钮露出来，方便重播或退出
                    binding.playerView.controllerShowTimeoutMs = 0
                    binding.playerView.showController()
                    return
                }
                if (isVodClip) {
                    showStatus("点播视频已播放结束\n按返回键换一个频道")
                    return
                }
                if (retryCount >= MAX_RETRY) {
                    showLoading("直播已断开，按返回键换一个频道")
                    return
                }
                scheduleRetry()
            }
        }
    }

    /** 解码失败时用同步 MediaCodec 重试一次，不少电视芯片的异步解码在个别编码上会直接失败 */
    private fun retryWithCompatDecode() {
        val pos = player?.currentPosition ?: 0L
        showLoading("编码不兼容，正在用兼容解码重试…")
        player?.release()
        player = null
        buildPlayer(compatDecode = true)
        startPlayback()
        if (pos > 0) player?.seekTo(pos)
    }

    private fun isDecodeError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> true

        else -> false
    }

    /** 内置 ExoPlayer 解不了时交给电视自带的播放器，能播的编码由系统播放器兜住 */
    private fun handOffToSystemPlayer(reason: String) {
        val file = localFile ?: return
        if (handedToSystemPlayer) return
        player?.pause()
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            showStatus("$reason\n文件路径无法共享给系统播放器，可换一个视频")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val launched = runCatching { startActivity(intent) }.isSuccess
        if (!launched) {
            showStatus("$reason\n本机没有可用的系统播放器，可换一个视频或换 H.264 / MKV 版本")
            return
        }
        handedToSystemPlayer = true
        showStatus("$reason\n已交给系统播放器打开，返回本页可换其他视频")
    }

    private fun startPlayback() {
        val exo = player ?: return
        if (webMode) return
        val raw = streamUrl.orEmpty()
        if (localFile == null && isLiveMode && !resolveDone && needsResolve(raw)) {
            resolveNonDirect(raw)
            return
        }
        binding.errorText.visibility = View.GONE
        showLoading("正在加载…")
        val item = buildMediaItem()
        if (isFlvStream()) {
            // Media3 默认解析器不注册 FLV，必须显式挂 FlvExtractor
            val flvFactory = ProgressiveMediaSource.Factory(
                playbackSourceFactory,
                ExtractorsFactory { arrayOf(FlvExtractor()) }
            )
            exo.setMediaSource(flvFactory.createMediaSource(item))
        } else {
            exo.setMediaItem(item)
        }
        exo.prepare()
        if (localFile != null && resumePositionMs > 0) {
            exo.seekTo(resumePositionMs)
            resumePositionMs = 0L
        }
        exo.playWhenReady = true
        binding.playerView.hideController()
    }

    private fun isFlvStream(): Boolean {
        val url = resolvedUrl ?: streamUrl.orEmpty()
        return resolvedMime == MimeTypes.VIDEO_FLV ||
            url.substringBefore('?').lowercase().endsWith(".flv")
    }

    /** 网页 / 跳转 / FLV 等非直链：先跟随重定向拿到真实流地址，再决定用播放器还是网页。 */
    private fun needsResolve(url: String): Boolean {
        if (url.isBlank() || url.startsWith("file")) return false
        val path = Uri.parse(url).path?.lowercase().orEmpty()
        val ext = path.substringAfterLast('.', "")
        if (url.contains("m3u8", true)) return false
        return ext !in setOf("mp4", "ts", "webm", "mkv", "m3u", "mp3", "aac")
    }

    private fun resolveNonDirect(url: String) {
        if (resolving) return
        resolving = true
        // 同一个频道刚探过就直接复用结果，避免每次进来都再发一次请求
        probeMemo[url]?.let { memo ->
            resolveDone = true
            resolving = false
            applyProbe(url, memo.finalUrl, memo.contentType, memo.code)
            return
        }
        showLoading("正在解析直播地址…")
        Thread {
            var finalUrl = url
            var contentType = ""
            var code = 0
            try {
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", BROWSER_UA)
                    .header("Accept", "*/*")
                    // 只要响应头判断类型，别让源站真的推流下来
                    .header("Range", "bytes=0-0")
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    code = response.code
                    finalUrl = response.request.url.toString()
                    contentType = response.header("Content-Type").orEmpty().lowercase()
                    Log.d("MyTVPlayer", "resolve code=$code type=$contentType final=$finalUrl")
                }
                if (code != 0 && code < 400) {
                    probeMemo[url] = ProbeMemo(finalUrl, contentType, code)
                }
            } catch (_: Throwable) {
            }
            runOnUiThread {
                resolving = false
                resolveDone = true
                applyProbe(url, finalUrl, contentType, code)
            }
        }.start()
    }

    private fun applyProbe(url: String, finalUrl: String, contentType: String, code: Int) {
        when {
            finalUrl.contains("error_account_pirated", true) -> {
                showStatus("这个频道源站返回「账号失效」占位视频\n按返回键换台")
            }
            code >= 400 && code != 0 -> {
                showStatus("直播源返回 HTTP $code，无法打开\n按返回键换台")
            }
            contentType.contains("flv") || finalUrl.substringBefore('?').endsWith(".flv") -> {
                resolvedUrl = finalUrl
                resolvedMime = MimeTypes.VIDEO_FLV
                applyReferer(finalUrl)
                startPlayback()
            }
            contentType.contains("mpegurl") || finalUrl.contains("m3u8", true) -> {
                resolvedUrl = finalUrl
                resolvedMime = MimeTypes.APPLICATION_M3U8
                startPlayback()
            }
            contentType.contains("mp4") || finalUrl.substringBefore('?').endsWith(".mp4") -> {
                resolvedUrl = finalUrl
                        resolvedMime = MimeTypes.VIDEO_MP4
                        isVodClip = true
                        startPlayback()
                    }
                    contentType.contains("html") || contentType.contains("text/") || contentType.isBlank() -> {
                        openWeb(url)
                    }
                    else -> {
                        // 没有明确类型时交给 ExoPlayer 自行探测，避免误判
                        resolvedUrl = finalUrl
                        startPlayback()
                    }
        }
    }

    private fun applyReferer(url: String) {
        val referer = when {
            url.contains("douyu", true) -> "https://www.douyu.com/"
            url.contains("huya", true) -> "https://www.huya.com/"
            else -> null
        } ?: return
        dataSourceFactory.setDefaultRequestProperties(mapOf("Referer" to referer))
    }

    private fun openWeb(url: String) {
        webMode = true
        player?.pause()
        binding.playerView.visibility = View.GONE
        binding.errorText.visibility = View.GONE
        hideLoading()
        val web = binding.webView
        web.visibility = View.VISIBLE
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.settings.userAgentString = BROWSER_UA
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        web.webChromeClient = WebChromeClient()
        web.webViewClient = WebViewClient()
        web.loadUrl(url)
    }

    private fun scheduleRetry() {
        resetRetryIfPlayedLongEnough()
        readyAt = 0L
        retryCount++
        // 重连不弹整屏提示，只用一行小字，避免打断正在看的人
        binding.errorText.visibility = View.GONE
        showLoading("正在重连…")
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, RETRY_DELAY_MS)
    }

    private fun resetRetryIfPlayedLongEnough() {
        if (readyAt > 0 && SystemClock.elapsedRealtime() - readyAt >= STABLE_PLAY_MS) {
            retryCount = 0
        }
    }

    private fun showLoading(text: String) {
        if (webMode) return
        binding.loadingText.text = text
        binding.loadingOverlay.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        binding.loadingOverlay.visibility = View.GONE
    }

    private fun showStatus(text: String) {
        hideLoading()
        binding.errorText.text = text
        binding.errorText.visibility = View.VISIBLE
    }

    private fun buildMediaItem(): MediaItem {
        val file = localFile
        if (file != null) return buildLocalMediaItem(file)

        val url = resolvedUrl ?: streamUrl.orEmpty()
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        val mime = resolvedMime
        if (mime != null) {
            builder.setMimeType(mime)
        } else if (isLiveMode && !isVodClip && looksLikeHls(url)) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    private fun looksLikeHls(url: String): Boolean {
        if (url.contains("m3u8", true) || url.contains("/hls/", true)) return true
        val path = Uri.parse(url).path?.lowercase().orEmpty()
        if (path.endsWith(".m3u8") || path.endsWith(".m3u")) return true
        val ext = path.substringAfterLast('.', "")
        return ext.isEmpty() || ext in setOf("php", "asp", "aspx", "jsp", "do", "cgi")
    }

    private fun isMp4(url: String): Boolean {
        val path = Uri.parse(url).path?.lowercase().orEmpty()
        return path.endsWith(".mp4")
    }

    private fun buildLocalMediaItem(file: File): MediaItem {
        val subtitles = mutableListOf<MediaItem.SubtitleConfiguration>()
        val base = file.nameWithoutExtension
        file.parentFile?.listFiles()?.forEach { candidate ->
            if (!candidate.name.startsWith("$base.")) return@forEach
            val ext = candidate.extension.lowercase()
            val mime = when (ext) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                "vtt" -> MimeTypes.TEXT_VTT
                else -> null
            }
            if (mime != null) {
                subtitles.add(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(candidate))
                        .setMimeType(mime)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            }
        }

        val builder = MediaItem.Builder().setUri(Uri.fromFile(file))
        if (subtitles.isNotEmpty()) {
            builder.setSubtitleConfigurations(subtitles)
        }
        return builder.build()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 本地视频：按钮默认隐藏，按任意播放相关键先把按钮叫出来，这一下不再触发别的动作
        if (!isLiveMode && !webMode && event.keyCode in CONTROL_KEYS) {
            if (event.action == KeyEvent.ACTION_DOWN && !binding.playerView.isControllerFullyVisible) {
                binding.playerView.showController()
                controllerKeySwallowed = true
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && controllerKeySwallowed) {
                controllerKeySwallowed = false
                return true
            }
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_MENU && localFile != null) {
            // 菜单键：本地视频随时可以改用电视自带的播放器打开
            handedToSystemPlayer = false
            handOffToSystemPlayer("按菜单键改用系统播放器")
            return true
        }
        if (event.action == KeyEvent.ACTION_UP &&
            (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
        ) {
            if (webMode && binding.webView.canGoBack()) {
                binding.webView.goBack()
                return true
            }
            finish()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (webMode && binding.webView.canGoBack()) {
                binding.webView.goBack()
                return true
            }
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** 进入后台就释放解码器：电视硬解路数有限，留着会顶掉首页视频壁纸 */
    override fun onStop() {
        super.onStop()
        if (webMode) {
            binding.webView.onPause()
            return
        }
        resumePositionMs = player?.currentPosition ?: 0L
        handler.removeCallbacks(loadingShowRunnable)
        binding.playerView.player = null
        player?.release()
        player = null
        hideLoading()
    }

    override fun onStart() {
        super.onStart()
        if (webMode) {
            binding.webView.onResume()
            return
        }
        // 从后台回来重建播放器，接着刚才的位置继续放
        if (!missingResource && localFile != null && player == null) {
            triedCompatDecode = false
            retryCount = 0
            readyAt = 0L
            buildPlayer(compatDecode = false)
            startPlayback()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PATH = "video_path"
        const val EXTRA_TITLE = "video_title"
        const val EXTRA_URL = "video_url"
        const val EXTRA_LIVE = "video_live"

        private const val MAX_RETRY = 3
        private const val RETRY_DELAY_MS = 2500L
        private const val CONTROLLER_TIMEOUT_MS = 3000
        private const val TAG = "MyTVPlayer"

        /** 能唤醒播放按钮的按键（遥控器 OK、左右快进快退、播放暂停等） */
        private val CONTROL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_REWIND
        )
        private const val STABLE_PLAY_MS = 20_000L

        /** 探测结果缓存：同一频道再次打开直接复用，少发一次请求 */
        private data class ProbeMemo(val finalUrl: String, val contentType: String, val code: Int)
        private val probeMemo = java.util.concurrent.ConcurrentHashMap<String, ProbeMemo>()
        private const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 8.0.0; SmartTV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
