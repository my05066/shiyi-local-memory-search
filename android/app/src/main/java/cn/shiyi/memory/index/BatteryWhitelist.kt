package cn.shiyi.memory.index

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import cn.shiyi.memory.GuideActivity
import cn.shiyi.memory.R

fun batteryWhitelistStatus(isWhitelisted: Boolean): String =
    if (isWhitelisted) "已加入省电白名单，后台索引可正常运行"
    else "未加入白名单，荣耀可能在后台杀掉索引"

internal fun Activity.refreshBatteryWhitelist(buttonId: Int) {
    val isWhitelisted =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    findViewById<TextView>(R.id.battery_whitelist_status).text = batteryWhitelistStatus(isWhitelisted)
    findViewById<Button>(buttonId).apply {
        isEnabled = !isWhitelisted
        text = if (isWhitelisted) "已加入省电白名单" else "加入省电白名单"
    }
}

internal fun Activity.requestBatteryWhitelist() {
    val request = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.fromParts("package", packageName, null)
    )
    try {
        startActivity(request)
        return
    } catch (_: ActivityNotFoundException) {
        // 系统没有提供一键申请入口，改用应用设置。
    } catch (_: SecurityException) {
        // 系统限制一键申请，改用应用设置。
    }
    try {
        startActivity(GuideActivity.settingsIntent(this))
    } catch (_: ActivityNotFoundException) {
        // 应用设置也无法打开时，仍提示用户手动操作。
    } catch (_: SecurityException) {
        // 系统限制打开应用设置时，仍提示用户手动操作。
    }
    Toast.makeText(this, "请在设置中手动允许后台运行", Toast.LENGTH_SHORT).show()
}
