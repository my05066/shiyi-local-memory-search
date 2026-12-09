package cn.shiyi.memory

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.shiyi.memory.data.MediaItem
import cn.shiyi.memory.data.Pictures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ViewerActivity : ComponentActivity() {
    private var displayedBitmap: Bitmap? = null
    private var displayedPhoto: ImageView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val views = loadViews()
            applyWindowSettings(views.screen)
            if (views.layoutIncomplete) {
                views.showMessage(LAYOUT_ERROR)
                return
            }

            val name = intent.getStringExtra("name").orEmpty()
            views.photo.contentDescription = name.ifBlank { "图片" }
            views.name?.text = name.ifBlank { "文件名未知" }
            val date = intent.getLongExtra("date", 0L)
            val size = intent.getLongExtra("size", 0L)
            views.details?.text = "${formatDate(date)}\n${formatSize(size)}"
            val source = intent.getStringExtra("source").orEmpty()
            views.source?.text = source.ifBlank { "来源未知" }
            if (source == "示例相册") {
                findViewById<TextView>(R.id.viewer_copy_note)?.text = "这张图来自示例相册，这里保存一份副本"
            }

            val uri = intent.getStringExtra("uri")?.takeIf { it.isNotBlank() }?.let(Uri::parse)
            bindActions(uri, name)
            if (uri == null) {
                views.showMessage(IMAGE_ERROR)
                return
            }

            lifecycleScope.launch {
                var decoded: Bitmap? = null
                try {
                    withContext(Dispatchers.IO) {
                        decoded = Pictures.decode(this@ViewerActivity, uri, 2160)
                    }
                    val bitmap = decoded
                    if (bitmap == null) {
                        views.showMessage(IMAGE_ERROR)
                    } else {
                        views.photo.setImageBitmap(bitmap)
                        displayedPhoto = views.photo
                        displayedBitmap = bitmap
                        decoded = null
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    views.showMessage(IMAGE_ERROR)
                } finally {
                    // 退出时若解码刚完成，回收尚未交给视图的位图。
                    decoded?.recycle()
                }
            }
        } catch (_: Throwable) {
            try {
                val views = showFallback()
                applyWindowSettings(views.screen)
                views.showMessage(LAYOUT_ERROR)
            } catch (_: Throwable) {
                // 系统返回操作在备用界面也无法创建时仍然可用。
            }
        }
    }

    override fun onDestroy() {
        displayedPhoto?.setImageDrawable(null)
        displayedPhoto = null
        displayedBitmap?.recycle()
        displayedBitmap = null
        super.onDestroy()
    }

    private fun bindActions(uri: Uri?, name: String) {
        val save = findViewById<View>(R.id.viewer_save)
        save?.setOnClickListener {
            lifecycleScope.launch {
                try {
                    if (uri == null) {
                        toast("无法保存副本，原图地址缺失")
                        return@launch
                    }
                    save.isEnabled = false
                    val path = withContext(Dispatchers.IO) {
                        ViewerFileActions.saveCopy(this@ViewerActivity, uri, name)
                    }
                    toast("已保存到 $path", Toast.LENGTH_LONG)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    toast("保存副本失败，无法读取原图或写入副本")
                } finally {
                    save.isEnabled = true
                }
            }
        }
        findViewById<View>(R.id.viewer_share)?.setOnClickListener {
            try {
                if (uri == null) {
                    toast("无法分享，原图地址缺失")
                    return@setOnClickListener
                }
                val share = ViewerFileActions.shareIntent(this, uri)
                if (share.resolveActivity(packageManager) == null) {
                    toast("没有可以分享图片的应用")
                } else {
                    startActivity(Intent.createChooser(share, "分享图片"))
                }
            } catch (_: ActivityNotFoundException) {
                toast("没有可以分享图片的应用")
            } catch (_: Throwable) {
                toast("分享失败，无法将原图交给其他应用")
            }
        }
        findViewById<View>(R.id.viewer_open)?.setOnClickListener {
            try {
                if (uri == null) {
                    toast("无法打开，原图地址缺失")
                    return@setOnClickListener
                }
                startActivity(ViewerFileActions.openIntent(this, uri))
            } catch (_: ActivityNotFoundException) {
                toast("没有能打开这张图的应用")
            } catch (_: Throwable) {
                toast("打开失败，无法将原图交给其他应用")
            }
        }
    }

    private fun toast(text: String, duration: Int = Toast.LENGTH_SHORT) {
        Toast.makeText(this, text, duration).show()
    }

    private fun formatDate(date: Long): String {
        if (date <= 0L) return "日期未知"
        val formatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(date))
        return "日期 · $formatted"
    }

    private fun formatSize(size: Long): String {
        if (size <= 0L) return "大小未知"
        return if (size >= 1024L * 1024L) {
            String.format(Locale.CHINA, "大小 · %.1f MB", size / (1024.0 * 1024.0))
        } else {
            String.format(Locale.CHINA, "大小 · %.1f KB", size / 1024.0)
        }
    }

    private fun loadViews(): ViewerViews {
        try {
            setContentView(R.layout.activity_viewer)
        } catch (_: Throwable) {
            return showFallback()
        }
        val photo = findViewById<View>(R.id.full_image) as? ImageView
        val close = findViewById<View>(R.id.close)
        if (photo == null || close == null) return showFallback(layoutIncomplete = true)

        close.setOnClickListener { finish() }
        return ViewerViews(
            findViewById(R.id.screen),
            photo,
            findViewById<View>(R.id.viewer_name) as? TextView,
            findViewById<View>(R.id.viewer_message) as? TextView,
            details = findViewById<View>(R.id.viewer_details) as? TextView,
            source = findViewById<View>(R.id.viewer_source) as? TextView,
        )
    }

    private fun applyWindowSettings(screen: View?) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                window.setDecorFitsSystemWindows(false)
            } catch (_: Throwable) {
                // 保留系统默认的窗口布局。
            }
            try {
                window.insetsController?.setSystemBarsAppearance(
                    0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            } catch (_: Throwable) {
                // 保留系统默认的系统栏外观。
            }
        }
        try {
            screen?.applyScreenInsets()
        } catch (_: Throwable) {
            // 保留界面的初始内边距。
        }
    }

    private fun showFallback(layoutIncomplete: Boolean = false): ViewerViews {
        val padding = (14 * resources.displayMetrics.density + 0.5f).toInt()
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(19, 37, 29))
            setPadding(padding, padding, padding, padding)
        }
        val back = Button(this).apply {
            text = "返回"
            setOnClickListener { finish() }
        }
        val photo = ZoomImageView(this)
        val message = TextView(this).apply {
            setTextColor(Color.rgb(209, 227, 214))
            textSize = 14f
        }
        screen.addView(back, LinearLayout.LayoutParams(-2, -2))
        screen.addView(photo, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.addView(message, LinearLayout.LayoutParams(-1, -2))
        setContentView(screen)
        return ViewerViews(screen, photo, null, message, layoutIncomplete = layoutIncomplete)
    }

    private fun ViewerViews.showMessage(text: String) {
        if (message != null) {
            message.text = text
            message.visibility = View.VISIBLE
        } else {
            toast(text)
        }
    }

    private data class ViewerViews(
        val screen: View?,
        val photo: ImageView,
        val name: TextView?,
        val message: TextView?,
        val details: TextView? = null,
        val source: TextView? = null,
        val layoutIncomplete: Boolean = false,
    )

    companion object {
        private const val LAYOUT_ERROR = "查看器界面加载异常，请返回重试"
        private const val IMAGE_ERROR = "暂时无法打开这张图片。"

        fun intent(context: Context, media: MediaItem) = Intent(context, ViewerActivity::class.java)
            .putExtra("name", media.name).putExtra("uri", media.uri)
            .putExtra("date", media.date).putExtra("size", media.size)
            .putExtra("source", if (media.source == 1) "示例相册" else "相册 · ${media.album}")
    }
}
