package com.aitv.launcher.boot

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * 国产电视（TCL / 雷鸟这一套）自带「开机直达应用」能力：
 * 系统设置里存着 boot_app_componentname + boot_app_mode 两个 key，
 * 开机时由系统服务直接拉起这个组件。第三方应用拿不到 BOOT_COMPLETED，
 * 但只要能写系统设置（WRITE_SETTINGS），就能把这两个 key 指过来。
 *
 * 不支持这套 key 的机型（如模拟器、原生 Android TV）返回 false，走系统桌面选择。
 */
object BootDirect {

    private const val KEY_COMPONENT = "boot_app_componentname"
    private const val KEY_MODE = "boot_app_mode"

    /** 本机是否存在这套开机直达配置 */
    fun supported(context: Context): Boolean {
        val cr = context.contentResolver
        val mode = runCatching { Settings.System.getString(cr, KEY_MODE) }.getOrNull()
        val comp = runCatching { Settings.System.getString(cr, KEY_COMPONENT) }.getOrNull()
        return !mode.isNullOrBlank() || !comp.isNullOrBlank()
    }

    fun currentTarget(context: Context): String? = runCatching {
        Settings.System.getString(context.contentResolver, KEY_COMPONENT)
    }.getOrNull()

    fun canWrite(context: Context): Boolean =
        Build.VERSION.SDK_INT < 23 || runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    /** 当前是否就是本应用在开机直达 */
    fun isSet(context: Context): Boolean =
        currentTarget(context) == component(context)

    /** 把开机直达指向本应用 */
    fun set(context: Context): Boolean = try {
        val cr = context.contentResolver
        val ok1 = Settings.System.putString(cr, KEY_COMPONENT, component(context))
        val modeOk = if (Settings.System.getString(cr, KEY_MODE).isNullOrBlank()) {
            Settings.System.putString(cr, KEY_MODE, "boot_launcher")
        } else true
        android.util.Log.i("BootDirect", "set ok1=$ok1 modeOk=$modeOk now=${currentTarget(context)}")
        isSet(context)
    } catch (t: Throwable) {
        android.util.Log.e("BootDirect", "set failed: $t")
        false
    }

    /** 取消开机直达，回到电视自带桌面 */
    fun clear(context: Context): Boolean = runCatching {
        Settings.System.putString(context.contentResolver, KEY_COMPONENT, "")
        !isSet(context)
    }.getOrDefault(false)

    /** 申请「修改系统设置」权限的入口 */
    fun requestWriteSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private fun component(context: Context): String =
        "${context.packageName}/com.aitv.launcher.ui.MainActivity"
}
