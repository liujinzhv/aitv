package com.aitv.launcher.voice

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.aitv.launcher.App
import org.json.JSONObject

/**
 * 设备工具的自动化测试入口（只在 adb 自动化/联调时用）。
 *
 * 用法：am start -n com.aitv.launcher.tvapp/com.aitv.launcher.voice.DeviceToolTestActivity \
 *        --es type 打开 --es module 成长 --es value 萌宠家园
 * 也可以直接点名工具：--es tool open_app --es type 打开 --es module 应用 --es value 哔哩哔哩
 */
class DeviceToolTestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val type = intent.getStringExtra("type").orEmpty()
        val module = intent.getStringExtra("module").orEmpty()
        val value = intent.getStringExtra("value").orEmpty()
        val argName = intent.getStringExtra("key").orEmpty()
        val tool = intent.getStringExtra("tool").orEmpty().ifBlank { "device_action" }

        val call = JSONObject().apply {
            if (type.isNotBlank()) put("type", type)
            if (module.isNotBlank()) put("module", module)
            if (value.isNotBlank()) put("value", value)
            if (argName.isNotBlank()) put("key", argName)
        }.toString()

        val result = DeviceTools.invoke(this, tool, call)
        App.log("工具测试 $tool/$call → ok=${result.ok} ${result.speech}")
        Toast.makeText(this, result.speech, Toast.LENGTH_LONG).show()
        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2_000L)
    }
}
