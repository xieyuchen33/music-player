package com.example.musicplayer

import android.content.ComponentName
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

class QueueActivity : AppCompatActivity() {

    private lateinit var rvQueue: RecyclerView
    private lateinit var tvQueueEmpty: TextView

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private lateinit var queueAdapter: QueueAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_queue)

        rvQueue = findViewById(R.id.rvQueue)
        tvQueueEmpty = findViewById(R.id.tvQueueEmpty)

        rvQueue.layoutManager = LinearLayoutManager(this)
        queueAdapter = QueueAdapter { index ->
            // 点击队列里的歌，直接让后台切歌并播放
            mediaController?.seekToDefaultPosition(index)
            mediaController?.play()
        }
        rvQueue.adapter = queueAdapter

        initMediaController()
    }

    private fun initMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()

        controllerFuture?.addListener({
            mediaController = controllerFuture?.get()

            // 监听队列变化（比如自动切歌、或者换了歌单），实时刷新UI
            mediaController?.addListener(object : androidx.media3.common.Player.Listener {
                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                    updateQueueUI()
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    updateQueueUI()
                }
            })

            updateQueueUI()
        }, MoreExecutors.directExecutor())
    }

    // 从 MediaController 中提取真实的队列数据
    private fun updateQueueUI() {
        val controller = mediaController ?: return

        if (controller.mediaItemCount == 0) {
            tvQueueEmpty.visibility = View.VISIBLE
            rvQueue.visibility = View.GONE
            return
        }

        tvQueueEmpty.visibility = View.GONE
        rvQueue.visibility = View.VISIBLE

        val queueList = mutableListOf<QueueItem>()
        for (i in 0 until controller.mediaItemCount) {
            val item = controller.getMediaItemAt(i)
            // 从 MediaMetadata 里拿歌名和歌手（之前我们在详情页传过来的）
            val title = item.mediaMetadata.title?.toString() ?: "未知歌曲"
            val artist = item.mediaMetadata.artist?.toString() ?: "未知歌手"
            val isPlaying = (i == controller.currentMediaItemIndex)

            queueList.add(QueueItem(title, artist, isPlaying))
        }

        queueAdapter.submitList(queueList)
    }

    override fun onStop() {
        super.onStop()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }
}

// 队列专用的数据类
data class QueueItem(val title: String, val artist: String, val isPlaying: Boolean)

// 队列的 Adapter
class QueueAdapter(private val onItemClick: (Int) -> Unit) : RecyclerView.Adapter<QueueAdapter.QueueViewHolder>() {
    private var items: List<QueueItem> = emptyList()

    fun submitList(newItems: List<QueueItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    class QueueViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(android.R.id.text1)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QueueViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_1, parent, false)
        return QueueViewHolder(view)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int) {
        val item = items[position]

        // 如果是正在播放的歌，前面加个正在播放的提示
        val prefix = if (item.isPlaying) "▶ " else ""
        holder.title.text = "$prefix${item.title} - ${item.artist}"

        // 正在播放的歌曲文字变蓝，其他的变黑
        if (item.isPlaying) {
            holder.title.setTextColor(android.graphics.Color.parseColor("#2196F3"))
            holder.title.textSize = 18f
        } else {
            holder.title.setTextColor(android.graphics.Color.BLACK)
            holder.title.textSize = 16f
        }
        holder.title.setPadding(30, 30, 30, 30)

        holder.itemView.setOnClickListener {
            onItemClick(position)
        }
    }

    override fun getItemCount() = items.size
}