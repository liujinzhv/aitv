package com.aitv.launcher.update

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import com.aitv.launcher.BuildConfig
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.ui.MainActivity
import com.aitv.launcher.util.toast
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内直接下载 APK。
 *
 * 不使用系统 DownloadManager：部分 Android TV / 模拟器镜像上任务会一直停在
 * “已入队”状态，Download 目录里只有一个 0 字节占位文件，甚至什么都不生成。
 * 这里用 OkHttp 自己写文件，边下边更新通知，完成后校验字节数与 APK 文件头，
 * 再拉起系统安装器；无法自动安装时仍走“手动安装”兜底。
 */
object UpdateDownloader {

    private const val MIME_APK = "application/vnd.android.package-archive"
    private const val CHANNEL_ID = "app_update"
    private const val NOTIFICATION_ID = 4701
    private const val MIN_APK_BYTES = 1024L * 1024L
    private const val UA =
        "Mozilla/5.0 (Linux; Android 8.0.0; SmartTV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val downloading = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun start(activity: Activity, release: GiteeUpdate.Release) {
        val url = release.apkUrl
        if (url.isNullOrBlank()) {
            activity.toast("本次发布没有 APK 附件，请到发布页手动下载")
            activity.startActivity(
                Intent(activity, com.aitv.launcher.ui.BrowserActivity::class.java)
                    .putExtra(com.aitv.launcher.ui.BrowserActivity.EXTRA_URL, release.pageUrl)
            )
            return
        }
        if (!downloading.compareAndSet(false, true)) {
            activity.toast("新版本正在下载，请稍候")
            return
        }

        val fileName = fileNameFor(release.tag)
        val target = targetFile(activity, fileName)
        if (target == null) {
            downloading.set(false)
            activity.toast("下载失败：Download 目录不可写")
            return
        }

        Prefs.pendingDownloadId = 0L
        Prefs.pendingApkPath = target.absolutePath
        Prefs.lastApkPath = target.absolutePath
        Prefs.manualInstallNotice = false
        Prefs.installAttemptVersion = ""

        notifyProgress(activity, 0, 0, "正在连接 Gitee…")
        activity.toast("已开始后台下载，完成后自动打开安装")

        val appContext = activity.applicationContext
        worker.execute {
            try {
                download(url, target) { read, total ->
                    val percent = if (total > 0) ((read * 100) / total).toInt() else -1
                    val text = if (total > 0) {
                        "${formatBytes(read)} / ${formatBytes(total)}"
                    } else {
                        formatBytes(read)
                    }
                    notifyProgress(appContext, percent, read, text)
                }
                if (target.length() < MIN_APK_BYTES || !looksLikeApk(target)) {
                    throw IllegalStateException(
                        "下载文件不是完整 APK（${target.length()} 字节）"
                    )
                }
                downloading.set(false)
                Prefs.pendingDownloadId = -1L
                Prefs.pendingApkPath = target.absolutePath
                Prefs.lastApkPath = target.absolutePath
                Prefs.manualInstallNotice = true
                main.post {
                    Toast.makeText(
                        appContext,
                        "新版本已下载：${target.name}（${formatBytes(target.length())}）",
                        Toast.LENGTH_LONG
                    ).show()
                    notifyDownloaded(appContext, target)
                    val host = if (activity.isFinishing || activity.isDestroyed) {
                        appContext
                    } else {
                        activity
                    }
                    if (install(host, target)) {
                        Prefs.pendingApkPath = ""
                    }
                }
            } catch (t: Throwable) {
                downloading.set(false)
                runCatching { if (target.exists()) target.delete() }
                Prefs.pendingDownloadId = -1L
                Prefs.pendingApkPath = ""
                Prefs.manualInstallNotice = false
                main.post {
                    cancelNotification(appContext)
                    Toast.makeText(
                        appContext,
                        "新版本下载失败：${t.message ?: "网络异常"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun download(
        url: String,
        target: File,
        onProgress: (read: Long, total: Long) -> Unit
    ) {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "*/*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("服务器返回空响应")
            val total = body.contentLength()
            if (total in 1 until MIN_APK_BYTES) {
                error("服务器返回 ${total} 字节，不是 APK 文件")
            }
            var lastNotify = 0L
            var readTotal = 0L
            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastNotify >= 500 || (total > 0 && readTotal >= total)) {
                            lastNotify = now
                            onProgress(readTotal, total)
                        }
                    }
                    output.fd.sync()
                }
            }
            if (total > 0 && readTotal != total) {
                error("下载不完整：$readTotal / $total 字节")
            }
            if (readTotal < MIN_APK_BYTES) {
                error("下载文件过小：$readTotal 字节")
            }
        }
    }

    /** 从系统设置返回、或应用重新进前台时补一次安装 */
    fun installIfReady(activity: Activity) {
        val path = Prefs.pendingApkPath
        if (path.isBlank()) return
        val file = File(path)
        if (!file.exists() || !file.canRead()) {
            Prefs.pendingApkPath = ""
            return
        }
        if (install(activity, file)) {
            Prefs.pendingApkPath = ""
        }
    }

    /**
     * 从安装器/下载通知返回后调用：版本号没变化说明系统没完成安装，
     * 此时明确告知“系统限制，只能手动安装”，并给出下载目录路径。
     */
    fun checkInstallResult(activity: Activity): Boolean {
        val attempted = Prefs.installAttemptVersion
        if (attempted.isBlank()) {
            if (!Prefs.manualInstallNotice) return false
            showManualDialog(activity)
            return true
        }
        if (BuildConfig.VERSION_NAME != attempted) {
            Prefs.installAttemptVersion = ""
            Prefs.manualInstallNotice = false
            Prefs.lastApkPath = ""
            cancelNotification(activity)
            return false
        }
        if (!Prefs.manualInstallNotice) return false
        showManualDialog(activity)
        return true
    }

    /** 新包已替换旧包：清理下载/安装临时状态，并撤掉“新版本已下载”通知 */
    fun clearAfterUpdate(context: Context) {
        Prefs.pendingDownloadId = -1L
        Prefs.pendingApkPath = ""
        Prefs.lastApkPath = ""
        Prefs.installAttemptVersion = ""
        Prefs.manualInstallNotice = false
        cancelNotification(context)
    }

    private fun showManualDialog(activity: Activity) {
        Prefs.manualInstallNotice = false
        Prefs.installAttemptVersion = ""
        cancelNotification(activity)
        val path = Prefs.lastApkPath
        val name = path.takeIf { it.isNotBlank() }?.let { File(it).name }
            ?: "smarttv-*.apk"
        val text = buildString {
            append("新版本已下载到电视的“下载 / Download”目录：\n")
            append(name)
            append("\n\n当前电视系统限制了应用内自动安装，无法自动完成。\n")
            append("请打开电视的文件管理器或媒体中心，进入“下载”目录，点击这个 APK 手动安装。")
            if (path.isNotBlank()) append("\n\n完整路径：\n").append(path)
        }
        AlertDialog.Builder(activity, R.style.LightDialogTheme)
            .setTitle("需要手动安装新版本")
            .setMessage(text)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun notifyProgress(context: Context, percent: Int, bytes: Long, detail: String) {
        val manager = notificationManager(context)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在下载 智慧家庭TV 新版本")
            .setContentText(detail)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (percent in 0..100) {
            builder.setProgress(100, percent, false)
            builder.setSubText("$percent%")
        } else {
            builder.setProgress(0, 0, true)
            builder.setSubText(formatBytes(bytes))
        }
        manager.notify(NOTIFICATION_ID, builder.build())
    }

    private fun notifyDownloaded(context: Context, file: File) {
        val manager = notificationManager(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "已保存 ${formatBytes(file.length())}，路径“下载”目录：${file.name}。" +
            "若未自动弹出安装界面，请手动打开安装。"
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("新版本已下载")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun notificationManager(context: Context): NotificationManager {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_LOW)
        )
        return manager
    }

    private fun cancelNotification(context: Context) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(NOTIFICATION_ID)
    }

    private fun install(context: Context, file: File): Boolean = runCatching {
        Prefs.installAttemptVersion = BuildConfig.VERSION_NAME
        Prefs.lastApkPath = file.absolutePath
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MIME_APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrElse {
        Toast.makeText(
            context,
            "拉起安装器失败：${it.message ?: "系统限制"}",
            Toast.LENGTH_LONG
        ).show()
        false
    }

    /** 优先写公共 Download 目录；电视/模拟器不允许时回退到应用专属目录 */
    private fun targetFile(context: Context, fileName: String): File? {
        val publicDir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        )
        val publicFile = File(publicDir, fileName)
        val publicOk = runCatching {
            publicDir.mkdirs()
            if (publicFile.exists()) publicFile.delete()
            FileOutputStream(publicFile).use { it.write(0) }
            publicFile.delete()
            true
        }.getOrDefault(false)
        if (publicOk) return publicFile

        val appDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        appDir.mkdirs()
        val appFile = File(appDir, fileName)
        runCatching { if (appFile.exists()) appFile.delete() }
        return appFile
    }

    private fun looksLikeApk(file: File): Boolean {
        if (file.length() < MIN_APK_BYTES) return false
        return runCatching {
            file.inputStream().use { input ->
                val head = ByteArray(4)
                if (input.read(head) != 4) return@use false
                head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
                    head[2] == 0x03.toByte() && head[3] == 0x04.toByte()
            }
        }.getOrDefault(false)
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun fileNameFor(tag: String): String {
        val safe = tag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "smarttv-$safe-tvapp.apk"
    }
}
