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
import android.widget.TextView
import android.widget.Toast
import cn.shiyi.memory.index.refreshBatteryWhitelist
import cn.shiyi.memory.index.requestBatteryWhitelist

class GuideActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_guide)
        findViewById<View>(R.id.screen).applyScreenInsets()
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.app_settings).setOnClickListener { startActivity(settingsIntent(this)) }
        findViewById<View>(R.id.battery_whitelist_request).setOnClickListener { requestBatteryWhitelist() }
        refreshBatteryWhitelist(R.id.battery_whitelist_request)
        findViewById<View>(R.id.battery_settings).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                startActivity(settingsIntent(this))
            } catch (_: SecurityException) {
                startActivity(settingsIntent(this))
            }
        }
        bindCrashRecord()
    }

    override fun onResume() {
        super.onResume()
        refreshBatteryWhitelist(R.id.battery_whitelist_request)
    }

    private fun bindCrashRecord() {
        val record = CrashLogStore.latest(this)
        val time = findViewById<TextView>(R.id.crash_record_time)
        val path = findViewById<TextView>(R.id.crash_record_path)
        val details = findViewById<TextView>(R.id.crash_record_details)
        val view = findViewById<View>(R.id.view_crash_record)
        val share = findViewById<View>(R.id.share_crash_record)

        time.text = record?.time ?: "暂无运行记录"
        view.isEnabled = record != null
        share.isEnabled = record != null
        if (record == null) return

        path.text = record.path
        path.visibility = View.VISIBLE
        view.setOnClickListener {
            details.text = record.text
            details.visibility = View.VISIBLE
        }
        share.setOnClickListener {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, record.text)
            }
            try {
                startActivity(Intent.createChooser(send, "分享记录"))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "暂时无法分享记录。", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        fun settingsIntent(context: Context) =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }
}
