package com.aitv.launcher.ui

import android.app.Activity
import android.app.AlertDialog
import com.aitv.launcher.media.MediaScanner

/**
 * 媒体文件被删掉 / 存储卡拔掉以后，列表里还留着旧记录：
 * 播放时不要直接崩，弹一个提示框，顺手触发一次重新扫描，扫完回到列表。
 */
object MediaMissing {

    fun show(activity: Activity, kindLabel: String, onFinished: () -> Unit = {}) {
        if (activity.isFinishing) {
            onFinished()
            return
        }
        var finished = false
        fun done() {
            if (finished) return
            finished = true
            onFinished()
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("资源已过期")
            .setMessage("$kindLabel 文件已经找不到了，正在重新扫描媒体库…")
            .setCancelable(false)
            .setPositiveButton("返回", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                done()
            }
        }
        dialog.setOnDismissListener { done() }
        dialog.show()
        val shownAt = System.currentTimeMillis()

        Thread {
            runCatching {
                MediaScanner.invalidate()
                MediaScanner.scanAll(activity.applicationContext, force = true)
            }
            // 扫描可能只有几百毫秒，太快关掉用户根本看不到提示，至少停 1.5 秒
            val elapsed = System.currentTimeMillis() - shownAt
            if (elapsed < MIN_SHOW_MS) Thread.sleep(MIN_SHOW_MS - elapsed)
            activity.runOnUiThread {
                if (!finished && !activity.isFinishing) {
                    dialog.setMessage("$kindLabel 已重新扫描完成")
                    dialog.dismiss()
                } else {
                    done()
                }
            }
        }.start()
    }

    private const val MIN_SHOW_MS = 1500L
}
