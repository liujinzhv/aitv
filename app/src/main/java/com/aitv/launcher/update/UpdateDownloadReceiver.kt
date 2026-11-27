package com.aitv.launcher.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 安装包替换后清理旧版本遗留的下载/安装提示 */
class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            UpdateDownloader.clearAfterUpdate(context.applicationContext)
        }
    }
}
