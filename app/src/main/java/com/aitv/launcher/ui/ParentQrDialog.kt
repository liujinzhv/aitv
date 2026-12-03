package com.aitv.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ViewGroup
import com.aitv.launcher.Prefs
import com.aitv.launcher.databinding.DialogParentQrBinding
import com.aitv.launcher.growth.ParentGrowthServer
import com.aitv.launcher.util.QrCode
import com.aitv.launcher.util.StorageUtils

/** 家长端二维码：打开即启动本地服务，关闭即停止 */
class ParentQrDialog(private val host: Activity) : Dialog(host) {

    private lateinit var binding: DialogParentQrBinding
    private var server: ParentGrowthServer? = null
    private var running = false
    private var portUsed = Prefs.uploadPort + 1
    private var submittedCount = 0
    private var qrUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = DialogParentQrBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        binding.btnClose.setOnClickListener { dismiss() }
        binding.btnClose.requestFocus()
        setOnDismissListener { stopServer() }
        startServer(Prefs.uploadPort + 1)
    }

    private fun startServer(preferredPort: Int) {
        stopServer()
        var port = preferredPort.coerceIn(1024, 65535)
        var attempt = 0
        var lastError = ""
        while (attempt < 6) {
            try {
                val candidate = ParentGrowthServer(host, port) { name ->
                    host.runOnUiThread {
                        submittedCount++
                        binding.statusText.text = "已收到 $submittedCount 次提交 · 最近：$name"
                    }
                }
                candidate.start()
                server = candidate
                running = true
                portUsed = port
                updateUi()
                return
            } catch (t: Throwable) {
                lastError = t.message ?: "端口被占用"
                attempt++
                port++
            }
        }
        running = false
        server = null
        binding.urlText.text = "启动失败"
        binding.statusText.text = "无法监听端口：$lastError"
        binding.qrImage.setImageBitmap(null)
    }

    private fun stopServer() {
        runCatching { server?.stop() }
        server = null
        running = false
    }

    private fun updateUi() {
        if (!running) {
            binding.urlText.text = "服务已停止"
            binding.statusText.text = "关闭弹窗后服务已结束"
            showQr(null)
            return
        }
        val ip = StorageUtils.localIpv4().firstOrNull()
        if (ip == null) {
            binding.urlText.text = "未连接 WiFi"
            binding.statusText.text = "请先让电视连上路由器，再重新打开"
            showQr(null)
            return
        }
        val url = "http://$ip:$portUsed"
        binding.urlText.text = url
        binding.statusText.text = "家长端服务运行中 · 等待手机扫码"
        showQr(url)
    }

    private fun showQr(url: String?) {
        if (url == null) {
            qrUrl = null
            binding.qrImage.setImageBitmap(null)
            return
        }
        if (url == qrUrl) return
        val px = (230 * host.resources.displayMetrics.density).toInt()
        binding.qrImage.setImageBitmap(QrCode.encode(url, px))
        qrUrl = url
    }
}