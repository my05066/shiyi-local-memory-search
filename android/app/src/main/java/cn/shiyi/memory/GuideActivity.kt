package cn.shiyi.memory

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View

class GuideActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_guide)
        findViewById<View>(R.id.screen).applyScreenInsets()
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.app_settings).setOnClickListener { startActivity(settingsIntent(this)) }
        findViewById<View>(R.id.battery_settings).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                startActivity(settingsIntent(this))
            } catch (_: SecurityException) {
                startActivity(settingsIntent(this))
            }
        }
    }

    companion object {
        fun settingsIntent(context: Context) =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }
}
