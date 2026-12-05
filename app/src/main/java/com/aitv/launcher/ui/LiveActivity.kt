package com.aitv.launcher.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityLiveBinding
import com.aitv.launcher.media.ImageLoader
import com.aitv.launcher.media.LiveRepo
import com.aitv.launcher.model.LiveChannel
import com.aitv.launcher.util.dp
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.lightPageChrome
import com.aitv.launcher.util.keepScreenOn

/**
 * 大屏直播频道墙：先展示本地缓存，再后台刷新直播源；
 * 台标图片和频道信息都会落盘，断网或重启后仍能快速打开。
 */
class LiveActivity : BaseActivity() {

    private lateinit var binding: ActivityLiveBinding
    private lateinit var adapter: LiveWallAdapter
    private var channels: List<LiveChannel> = emptyList()
    private var logoJobStarted = false

    /** 语音指令带过来的频道名，等频道加载完再自动播 */
    private var pendingChannelName: String = ""

    /** 语音「上/下一台」的广播接收器 */
    private val voiceReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != com.aitv.launcher.voice.VoiceExecutor.LIVE_ACTION) return
            val list = channels
            if (list.isEmpty()) {
                Toast.makeText(this@LiveActivity, "频道还没加载完", Toast.LENGTH_SHORT).show()
                return
            }
            val current = list.indexOfFirst { it.url == adapter.activeUrl }
            val cmd = intent.getStringExtra(com.aitv.launcher.voice.VoiceExecutor.LIVE_CMD)
            val next = when (cmd) {
                com.aitv.launcher.voice.VoiceExecutor.LIVE_CMD_NEXT ->
                    if (current < 0) 0 else (current + 1) % list.size
                com.aitv.launcher.voice.VoiceExecutor.LIVE_CMD_PREV ->
                    if (current < 0) list.size - 1 else (current - 1 + list.size) % list.size
                else -> return
            }
            play(list[next])
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLiveBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()
        pendingChannelName = intent?.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty()
        alive = true
        runCatching {
            registerReceiver(
                voiceReceiver,
                android.content.IntentFilter(com.aitv.launcher.voice.VoiceExecutor.LIVE_ACTION)
            )
        }

        adapter = LiveWallAdapter(
            onClick = { channel -> play(channel) },
            onFavorite = { channel -> toggleFavorite(channel) }
        )
        val columns = if (isPhonePortrait) 3 else if (resources.configuration.screenWidthDp >= 1100) 4 else 3
        val grid = GridLayoutManager(this, columns)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (adapter.getItemViewType(position) == LiveWallAdapter.TYPE_GROUP) columns else 1
            }
        }
        binding.channelGrid.layoutManager = grid
        binding.channelGrid.adapter = adapter
        binding.channelGrid.isFocusable = true
        binding.channelGrid.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS

        val cached = LiveRepo.cached()
        if (cached.isNotEmpty()) {
            // 频道已落 SQLite，打开页面直接渲染，不重新解析直播源；设置里改了源才全量刷新
            render(cached, "已加载本地频道 · ${cached.size} 个频道")
            cacheLogos(cached)
        } else if (!LiveRepo.hasSources()) {
            showEmpty("还没有配置直播源", true)
        } else {
            binding.statusText.text = "正在读取直播源…"
            refresh(force = false)
        }
    }

    private fun refresh(force: Boolean) {
        binding.statusText.text = if (force) "正在刷新直播源…" else "正在读取直播源…"
        LiveRepo.load(force, progress = { message ->
            runOnUiThread { binding.statusText.text = message }
        }) { list, fresh ->
            runOnUiThread {
                if (list.isEmpty()) {
                    if (channels.isEmpty()) {
                        showEmpty(
                            if (LiveRepo.hasSources()) {
                                "直播源里没有解析到可播放频道\n检查源地址是否可访问，或点右上角重新读取"
                            } else {
                                "还没有配置直播源\n在「设置 → 直播源」里粘贴 m3u / m3u8 地址"
                            },
                            !LiveRepo.hasSources()
                        )
                    } else {
                        binding.statusText.text = "刷新失败，继续使用本地缓存"
                    }
                    return@runOnUiThread
                }
                render(
                    list,
                    if (fresh) "已刷新 · ${list.size} 个频道" else "使用本地缓存 · ${list.size} 个频道"
                )
                cacheLogos(list)
            }
        }
    }

    private fun render(list: List<LiveChannel>, status: String, focusUrl: String? = null) {
        channels = list
        val favorites = LiveRepo.favorites()
            .distinctBy { it.url }
        val currentByUrl = list.associateBy { it.url }
        val mergedFavorites = favorites.map { currentByUrl[it.url] ?: it }
        val favoriteUrls = mergedFavorites.map { it.url }.toSet()
        val rest = list.filterNot { it.url in favoriteUrls }
        val grouped = rest.groupBy { it.group.ifBlank { "未分组" } }
        val rows = mutableListOf<LiveWallRow>()
        if (mergedFavorites.isNotEmpty()) {
            rows.add(LiveWallRow.Group("收藏频道", mergedFavorites.size))
            mergedFavorites
                .sortedWith(compareBy<LiveChannel> { it.playRank() }.thenBy { it.name })
                .forEach { rows.add(LiveWallRow.Channel(it)) }
        }
        for ((group, items) in grouped) {
            rows.add(LiveWallRow.Group(group, items.size))
            items.sortedWith(compareBy<LiveChannel> { it.playRank() }.thenBy { it.name })
                .forEach { rows.add(LiveWallRow.Channel(it)) }
        }

        val extraFavorites = mergedFavorites.count { it.url !in currentByUrl }
        val displayCount = list.size + extraFavorites
        val displayGroupCount = grouped.size + if (mergedFavorites.isNotEmpty()) 1 else 0
        binding.countText.text = "$displayCount 个频道 · $displayGroupCount 个分组"
        binding.statusText.text = status
        binding.emptyText.visibility = View.GONE
        binding.channelGrid.visibility = View.VISIBLE
        adapter.submit(rows, favoriteUrls)
        if (focusUrl != null) focusChannel(focusUrl) else focusFirstChannel()

        // 语音点播：频道列表就绪后直接开播
        if (pendingChannelName.isNotBlank()) {
            val wanted = pendingChannelName
            pendingChannelName = ""
            val target = findChannel(wanted)
            if (target != null) {
                binding.channelGrid.postDelayed({ play(target) }, 260)
            } else {
                Toast.makeText(this, "没找到频道：$wanted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 按名字找频道：「CCTV1」「央视一台」「湖南卫视」都能命中 */
    private fun findChannel(keyword: String): LiveChannel? {
        val key = keyword.replace(" ", "").replace("台", "").replace("频道", "")
        if (key.isBlank()) return null
        fun norm(s: String) = s.replace(" ", "").replace("台", "").replace("频道", "").lowercase()

        channels.firstOrNull { norm(it.name) == norm(key) }?.let { return it }
        channels.firstOrNull { norm(it.name).contains(norm(key)) }?.let { return it }
        channels.firstOrNull { norm(key).contains(norm(it.name)) && it.name.length >= 2 }?.let { return it }

        // CCTV1 / cctv-1 / 中央1台 这类写法归一化后再比一次
        val digits = Regex("(\\d+)").find(key)?.groupValues?.get(1)
        val isCctv = key.contains("cctv", true) || key.contains("央视") || key.contains("中央")
        if (digits != null && isCctv) {
            return channels.firstOrNull { norm(it.name).let { n -> n.contains("cctv") || n.contains("央视") || n.contains("中央") } && norm(it.name).contains(digits) }
        }
        return null
    }

    private fun toggleFavorite(channel: LiveChannel) {
        val favorites = LiveRepo.favorites()
        val exists = favorites.any { it.url == channel.url }
        if (exists) {
            LiveRepo.saveFavorites(favorites.filterNot { it.url == channel.url })
            Toast.makeText(this, "已取消收藏：${channel.name}", Toast.LENGTH_SHORT).show()
        } else {
            LiveRepo.saveFavorites(favorites + channel)
            Toast.makeText(this, "已收藏：${channel.name}", Toast.LENGTH_SHORT).show()
        }
        render(channels, binding.statusText.text.toString(), focusUrl = channel.url)
    }

    private fun showEmpty(message: String, needSource: Boolean) {
        binding.countText.text = "0 个频道"
        binding.statusText.text = if (needSource) "未配置直播源" else "没有可用频道"
        binding.emptyText.text = message
        binding.emptyText.visibility = View.VISIBLE
        binding.channelGrid.visibility = View.GONE
    }

    private fun play(channel: LiveChannel) {
        adapter.activeUrl = channel.url
        adapter.notifyDataSetChanged()
        startActivity(
            Intent(this, VideoPlayerActivity::class.java)
                .putExtra(VideoPlayerActivity.EXTRA_URL, channel.url)
                .putExtra(VideoPlayerActivity.EXTRA_TITLE, channel.name)
                .putExtra(VideoPlayerActivity.EXTRA_LIVE, true)
        )
    }

    private fun focusFirstChannel() {
        binding.channelGrid.postDelayed({
            val index = adapter.firstChannelPosition()
            if (index < 0) return@postDelayed
            val groupStart = adapter.groupStartOf(index)
            binding.channelGrid.scrollToPosition(groupStart)

            fun attempt(count: Int) {
                val holder = binding.channelGrid.findViewHolderForAdapterPosition(index)
                if (holder != null && holder.itemView.requestFocus()) {
                    binding.channelGrid.postDelayed({
                        binding.channelGrid.scrollToPosition(groupStart)
                    }, 120)
                    return
                }
                if (count < 8) {
                    binding.channelGrid.postDelayed({ attempt(count + 1) }, 120)
                } else {
                    binding.channelGrid.requestFocus()
                }
            }
            attempt(0)
        }, 300)
    }

    private fun focusChannel(url: String) {
        binding.channelGrid.postDelayed({
            val index = adapter.positionOf(url)
            if (index < 0) {
                focusFirstChannel()
                return@postDelayed
            }
            val groupStart = adapter.groupStartOf(index)
            binding.channelGrid.scrollToPosition(groupStart)
            binding.channelGrid.postDelayed({
                binding.channelGrid.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
                binding.channelGrid.postDelayed({
                    binding.channelGrid.scrollToPosition(groupStart)
                }, 150)
            }, 220)
        }, 220)
    }

    private fun cacheLogos(list: List<LiveChannel>) {
        if (logoJobStarted || list.none { !it.logo.isNullOrBlank() }) return
        logoJobStarted = true
        var lastRefresh = 0L
        LiveRepo.cacheLogos(
            list,
            onProgress = { done, total ->
                runOnUiThread {
                    binding.statusText.text = "台标缓存 $done / $total"
                    val now = System.currentTimeMillis()
                    if (done == total || now - lastRefresh >= 1000) {
                        lastRefresh = now
                        // 只刷新屏幕上看得见的格子，几千个频道时全量 notify 会把整页重绑一遍
                        adapter.refreshVisibleLogos(binding.channelGrid)
                    }
                }
            },
            onDone = {
                runOnUiThread {
                    logoJobStarted = false
                    binding.statusText.text = "频道与台标已缓存 · 共 ${list.size} 个频道"
                    adapter.refreshVisibleLogos(binding.channelGrid)
                }
            }
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        alive = false
        runCatching { unregisterReceiver(voiceReceiver) }
        super.onDestroy()
    }

    companion object {
        /** 语音点播：带频道名打开直播页，加载完自动播 */
        const val EXTRA_CHANNEL_NAME = "voice_channel_name"

        @Volatile
        private var alive = false

        /** 直播页是否还活着：语音「下一台」要判断有没有人接这个广播 */
        fun isAlive(): Boolean = alive
    }
}

private fun LiveChannel.sourceTag(): String? {
    val lower = url.lowercase()
    val path = lower.substringBefore('?')
    return when {
        lower.contains("live.metshop.top") -> "非直链"
        lower.contains("live.264788.xyz") -> "失效源"
        path.endsWith(".mp4") -> "点播"
        path.endsWith(".flv") -> "FLV"
        else -> null
    }
}

private fun LiveChannel.playRank(): Int = when (sourceTag()) {
    null -> 0
    "点播" -> 1
    else -> 2
}

sealed class LiveWallRow {
    data class Group(val name: String, val count: Int) : LiveWallRow()
    data class Channel(val channel: LiveChannel) : LiveWallRow()
}

class LiveWallAdapter(
    private val onClick: (LiveChannel) -> Unit,
    private val onFavorite: (LiveChannel) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val rows = mutableListOf<LiveWallRow>()
    private val accent = ColorStateList.valueOf(0xFF2563EB.toInt())
    private var favoriteUrls: Set<String> = emptySet()

    /** 最近一次播放的频道，回到频道墙后保持选中效果 */
    var activeUrl: String? = null

    fun submit(newRows: List<LiveWallRow>, favorites: Set<String>) {
        rows.clear()
        rows.addAll(newRows)
        favoriteUrls = favorites
        notifyDataSetChanged()
    }

    fun positionOf(url: String): Int = rows.indexOfFirst {
        it is LiveWallRow.Channel && it.channel.url == url
    }

    fun firstChannelPosition(): Int = rows.indexOfFirst { it is LiveWallRow.Channel }

    fun groupStartOf(index: Int): Int {
        for (i in index downTo 0) {
            if (rows[i] is LiveWallRow.Group) return i
        }
        return 0
    }

    fun refreshVisibleLogos(recycler: RecyclerView?) {
        val layoutManager = recycler?.layoutManager as? GridLayoutManager ?: return
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return
        for (index in first..last) {
            val row = rows.getOrNull(index) ?: continue
            if (row is LiveWallRow.Channel && LiveRepo.hasLogo(row.channel)) {
                notifyItemChanged(index)
            }
        }
    }

    override fun getItemViewType(position: Int): Int {
        return if (rows[position] is LiveWallRow.Group) TYPE_GROUP else TYPE_CHANNEL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_GROUP) {
            GroupVH(inflater.inflate(R.layout.item_live_group, parent, false))
        } else {
            val view = inflater.inflate(R.layout.item_live_channel, parent, false)
            view.focusScale(1.04f, 10f)
            ChannelVH(view)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is LiveWallRow.Group -> (holder as GroupVH).bind(row)
            is LiveWallRow.Channel -> (holder as ChannelVH).bind(row.channel)
        }
    }

    override fun getItemCount(): Int = rows.size

    class GroupVH(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.liveGroupName)

        fun bind(row: LiveWallRow.Group) {
            name.text = "${row.name}  ·  ${row.count} 个频道"
        }
    }

    inner class ChannelVH(view: View) : RecyclerView.ViewHolder(view) {
        private val logo: ImageView = view.findViewById(R.id.channelLogo)
        private val name: TextView = view.findViewById(R.id.channelName)
        private val group: TextView = view.findViewById(R.id.channelGroup)
        private val favorite: TextView = view.findViewById(R.id.channelFavorite)
        private var longPressFavorite = false

        fun bind(channel: LiveChannel) {
            itemView.isFocusable = true
            itemView.isFocusableInTouchMode = true
            itemView.isSelected = channel.url == activeUrl
            name.text = channel.name
            val tag = channel.sourceTag()
            group.text = if (tag == null) channel.group else "${channel.group} · $tag"
            itemView.contentDescription = "${channel.name} ${channel.group}"
            itemView.setOnClickListener { onClick(channel) }
            itemView.setOnLongClickListener {
                onFavorite(channel)
                true
            }
            itemView.setOnKeyListener { _, keyCode, event ->
                // 收藏只认「长按确认键」；菜单键在直播页不再触发收藏
                val center = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                if (!center) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN) {
                    // 长按会连发 repeat，用 longPressFavorite 保证一次长按只切换一次
                    if (event.isLongPress && !longPressFavorite) {
                        longPressFavorite = true
                        onFavorite(channel)
                        return@setOnKeyListener true
                    }
                    longPressFavorite = false
                    return@setOnKeyListener false
                }
                if (event.action == KeyEvent.ACTION_UP && longPressFavorite) {
                    longPressFavorite = false
                    return@setOnKeyListener true
                }
                false
            }
            favorite.visibility = if (channel.url in favoriteUrls) View.VISIBLE else View.GONE

            val file = LiveRepo.logoFile(channel)
            if (file != null && file.exists() && file.length() > 0) {
                logo.imageTintList = null
                logo.setPadding(0, 0, 0, 0)
                ImageLoader.loadFile(logo, file.absolutePath, itemView.context.dp(180f), itemView.context.dp(90f))
            } else {
                logo.imageTintList = accent
                logo.setPadding(itemView.context.dp(16f), itemView.context.dp(14f), itemView.context.dp(16f), itemView.context.dp(14f))
                logo.setImageResource(R.drawable.ic_tv)
            }
        }
    }

    companion object {
        const val TYPE_GROUP = 0
        const val TYPE_CHANNEL = 1
    }
}
