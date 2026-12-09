package cn.shiyi.memory

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.shiyi.memory.data.MediaItem
import cn.shiyi.memory.data.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(0,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        }
        setContentView(R.layout.activity_viewer)
        findViewById<View>(R.id.screen).applyScreenInsets()
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        val photo = findViewById<ImageView>(R.id.full_image)
        val name = intent.getStringExtra("name").orEmpty()
        photo.contentDescription = name
        findViewById<TextView>(R.id.viewer_name).text = name
        val source = findViewById<TextView>(R.id.viewer_source)
        source.text = intent.getStringExtra("source")
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                intent.getStringExtra("uri")?.let { uri ->
                    runCatching { Pictures.decode(this@ViewerActivity, Uri.parse(uri), 2160) }.getOrNull()
                }
            }
            if (bitmap == null) source.text = "暂时无法打开这张图片。"
            else photo.setImageBitmap(bitmap)
        }
    }

    companion object {
        fun intent(context: Context, media: MediaItem) = Intent(context, ViewerActivity::class.java)
            .putExtra("name", media.name).putExtra("uri", media.uri)
            .putExtra("source", if (media.source == 1) "示例相册" else "相册 · ${media.album}")
    }
}
