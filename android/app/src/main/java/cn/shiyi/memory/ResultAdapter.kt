package cn.shiyi.memory

import android.graphics.Bitmap
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.shiyi.memory.data.MediaItem
import cn.shiyi.memory.data.Pictures
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ResultRow(val media: MediaItem, val score: Double)

internal class ResultAdapter(private val scope: CoroutineScope, private val open: (ResultRow) -> Unit) :
    ListAdapter<ResultRow, ResultAdapter.Holder>(object : DiffUtil.ItemCallback<ResultRow>() {
        override fun areItemsTheSame(oldItem: ResultRow, newItem: ResultRow) = oldItem.media.id == newItem.media.id
        override fun areContentsTheSame(oldItem: ResultRow, newItem: ResultRow) = oldItem == newItem
    }) {
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.thumbnail)
        var load: Job? = null
    }

    private val thumbnails = object : android.util.LruCache<Pair<Long, Long>, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Pair<Long, Long>, value: Bitmap) = value.byteCount
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_result, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val media = row.media
        val view = holder.itemView
        view.findViewById<TextView>(R.id.file_name).text = media.name
        view.findViewById<TextView>(R.id.score).text = "相关度 ${(row.score * 100).roundToInt()}%"
        val date = if (media.date > 0) dateFormat.format(Instant.ofEpochMilli(media.date)) else "日期未知"
        view.findViewById<TextView>(R.id.meta).text = "${media.album} · $date"
        view.setOnClickListener { open(row) }
        holder.load?.cancel()
        holder.image.setImageDrawable(null)
        val key = media.id to media.modified
        val cached = thumbnails.get(key)
        if (cached != null) {
            holder.image.setImageBitmap(cached)
            return
        }
        holder.load = scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { Pictures.decode(view.context, Uri.parse(media.uri), 400) }.getOrNull()
            }
            if (bitmap != null) thumbnails.put(key, bitmap)
            holder.image.setImageBitmap(bitmap)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.load?.cancel()
        holder.image.setImageDrawable(null)
    }

    private companion object {
        val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd").withZone(ZoneId.systemDefault())
    }
}
