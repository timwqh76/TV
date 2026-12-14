package com.example.livetv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : Activity() {

    companion object {
        const val PRESET_IPTV_API_1 = "https://gcore.jsdelivr.net/gh/Guovin/iptv-api@gd/output/result.m3u"
        const val PRESET_IPTV_API_2 = "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.m3u"
        const val PRESET_ZBDS = "https://live.zbds.top/tv/iptv4.m3u"
        const val ATTEMPT_TIMEOUT_MS = 15000L

        // 内置：CGTN 官方在 cgtn.com 域名下公开发布的直播流
        val BUILTIN: List<Raw> = listOf(
            "CGTN 英语" to "english/cgtn-news",
            "CGTN 阿拉伯语（非24小时）" to "arabic/cgtn-a",
            "CGTN 纪录（非24小时）" to "document/cgtn-doc",
            "CGTN 法语（非24小时）" to "french/cgtn-f",
            "CGTN 俄语" to "russian/cgtn-r",
            "CGTN 西班牙语（非24小时）" to "espanol/cgtn-e"
        ).map { Raw(it.first, "CGTN 官方", "", "https://news.cgtn.com/resource/live/" + it.second + ".m3u8") }
    }

    private val accent = Color.parseColor("#10B981")
    private val dimColor = Color.parseColor("#8396B2")
    private val textColor = Color.parseColor("#E6EDF7")
    private val badColor = Color.parseColor("#EF4444")
    private val starColor = Color.parseColor("#FBBF24")

    private lateinit var store: Store
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var playerBox: FrameLayout
    private lateinit var overlay: View
    private lateinit var msgView: TextView
    private lateinit var nowView: TextView
    private lateinit var panel: View
    private lateinit var search: EditText
    private lateinit var chipsBox: LinearLayout
    private lateinit var infoView: TextView
    private lateinit var listView: ListView
    private lateinit var hideBad: CheckBox
    private lateinit var btnProbe: Button
    private lateinit var btnRatio: Button
    private lateinit var tabs: List<Button>
    private lateinit var adapter: ChannelAdapter

    private val ui = Handler(Looper.getMainLooper())
    private val ioPool = Executors.newCachedThreadPool()
    private val probePool = Executors.newFixedThreadPool(8)

    private var imported: List<Raw> = emptyList()
    private var chans: List<Channel> = emptyList()
    private var byKey: Map<String, Channel> = emptyMap()
    private var shown: List<Channel> = emptyList()
    private val status = ConcurrentHashMap<String, Int>()
    private val fav = LinkedHashSet<String>()
    private var recent: MutableList<String> = ArrayList()

    private val ratioNames = listOf("适应", "填充", "拉伸")
    private val ratioModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )
    private var ratio = 0

    // 手势：左半屏上下滑调亮度，右半屏上下滑调音量
    private lateinit var hudView: TextView
    private lateinit var audio: AudioManager
    private var gMode = 0 // 0 无，1 亮度，2 音量
    private var gDownX = 0f
    private var gDownY = 0f
    private var gStartBright = 0.5f
    private var gStartVol = 0
    private val gHideHud = Runnable { hudView.visibility = View.GONE }

    private var tab = 0
    private var group = "全部"
    private var cur: Channel? = null
    private var curOrder: List<String> = emptyList()
    private var curIdx = 0
    private var token = 0
    private var timeoutR: Runnable? = null

    @Volatile
    private var probing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            // 允许画面延伸到刘海 / 挖孔区域（横屏时左右两侧）
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        store = Store(this)

        playerView = findViewById(R.id.player)
        playerBox = findViewById(R.id.playerBox)
        overlay = findViewById(R.id.overlay)
        msgView = findViewById(R.id.msg)
        nowView = findViewById(R.id.now)
        panel = findViewById(R.id.panel)
        search = findViewById(R.id.search)
        chipsBox = findViewById(R.id.chips)
        infoView = findViewById(R.id.info)
        listView = findViewById(R.id.list)
        hideBad = findViewById(R.id.hideBad)
        btnProbe = findViewById(R.id.btnProbe)
        btnRatio = findViewById(R.id.btnRatio)
        hudView = findViewById(R.id.hud)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volumeControlStream = AudioManager.STREAM_MUSIC
        tabs = listOf<Button>(
            findViewById(R.id.tabAll),
            findViewById(R.id.tabFav),
            findViewById(R.id.tabRecent)
        )

        setupPlayer()
        setupUi()
        setupGestures()

        imported = store.loadImported()
        status.putAll(store.loadStatus())
        fav.addAll(store.loadStrings("fav"))
        recent = store.loadStrings("recent")
        rebuild()
        applyLayout()

        val last = recent.firstOrNull()
        if (last != null) {
            val ch = byKey[last]
            if (ch != null) play(ch)
        }
    }

    /* ---------------- 播放器 ---------------- */

    private fun setupPlayer() {
        val ds = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(10000)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ds))
            .build()
        playerView.player = player
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            overlay.visibility = if (v == View.VISIBLE) View.VISIBLE else View.GONE
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) onReady()
            }

            override fun onPlayerError(error: PlaybackException) {
                fail(token, curIdx)
            }
        })
    }

    private fun buildItem(url: String): MediaItem {
        val path = url.substringBefore('?').lowercase()
        val direct = listOf(".flv", ".mp4", ".mkv", ".ts", ".mpd", ".mp3", ".aac")
        val b = MediaItem.Builder().setUri(url)
        if (direct.none { path.endsWith(it) }) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    private fun rank(u: String): Int {
        val s = status[u]
        return when (s) {
            1 -> 0
            null -> 1
            else -> 2
        }
    }

    private fun play(ch: Channel) {
        token++
        val my = token
        cur = ch
        recent.remove(ch.key)
        recent.add(0, ch.key)
        while (recent.size > 30) recent.removeAt(recent.size - 1)
        store.saveStrings("recent", recent)
        val order = ch.sources.sortedBy { rank(it) }
        attempt(ch, order, 0, my)
        adapter.notifyDataSetChanged()
    }

    private fun attempt(ch: Channel, order: List<String>, i: Int, my: Int) {
        if (my != token) return
        timeoutR?.let { ui.removeCallbacks(it) }
        curOrder = order
        curIdx = i
        updateNow()
        if (i >= order.size) {
            player.stop()
            showMsg("该频道的 ${order.size} 个源都无法播放。\n试试其他频道，或点“测活”后再来。")
            return
        }
        showMsg(if (i > 0) "切换备用源 ${i + 1}/${order.size}…" else "加载中…")
        player.setMediaItem(buildItem(order[i]))
        player.prepare()
        player.playWhenReady = true
        val r = Runnable { fail(my, i) }
        timeoutR = r
        ui.postDelayed(r, ATTEMPT_TIMEOUT_MS)
    }

    private fun onReady() {
        timeoutR?.let { ui.removeCallbacks(it) }
        val u = curOrder.getOrNull(curIdx) ?: return
        if (status[u] != 1) {
            status[u] = 1
            store.saveStatus(status)
            adapter.notifyDataSetChanged()
        }
        msgView.visibility = View.GONE
    }

    private fun fail(my: Int, i: Int) {
        if (my != token) return
        timeoutR?.let { ui.removeCallbacks(it) }
        val ch = cur ?: return
        val u = curOrder.getOrNull(i)
        if (u != null) status[u] = 0
        store.saveStatus(status)
        adapter.notifyDataSetChanged()
        attempt(ch, curOrder, i + 1, my)
    }

    private fun switchSource() {
        val ch = cur ?: return
        if (curOrder.size < 2) {
            Toast.makeText(this, "该频道只有一个源", Toast.LENGTH_SHORT).show()
            return
        }
        token++
        val next = if (curIdx + 1 >= curOrder.size) 0 else curIdx + 1
        attempt(ch, curOrder, next, token)
    }

    private fun step(d: Int) {
        if (shown.isEmpty()) return
        val k = cur?.key
        val i = shown.indexOfFirst { it.key == k }
        val n = if (i < 0) 0 else (i + d + shown.size) % shown.size
        play(shown[n])
    }

    private fun showMsg(t: String) {
        msgView.text = t
        msgView.visibility = View.VISIBLE
    }

    private fun updateNow() {
        val c = cur ?: return
        val n = curOrder.size
        nowView.text = if (n > 1) c.name + "  源 " + minOf(curIdx + 1, n) + "/" + n else c.name
    }

    /* ---------------- 列表 ---------------- */

    private fun rebuild() {
        chans = Lists.merge(BUILTIN + imported)
        byKey = chans.associateBy { it.key }
        render()
        infoView.text = "共 ${chans.size} 个频道 · ${chans.sumOf { it.sources.size }} 个源"
    }

    /** 1 = 有可用源，0 = 所有源都失效，-1 = 还没测过 */
    private fun chStatus(ch: Channel): Int {
        var unknown = false
        for (u in ch.sources) {
            val s = status[u]
            if (s == 1) return 1
            if (s == null) unknown = true
        }
        return if (unknown) -1 else 0
    }

    private fun render() {
        val q = search.text.toString().trim().lowercase()
        val base: List<Channel> = when (tab) {
            1 -> chans.filter { fav.contains(it.key) }
            2 -> recent.mapNotNull { byKey[it] }
            else -> chans
        }
        val groups = listOf("全部") + base.map { it.group }.distinct().take(80)
        if (!groups.contains(group)) group = "全部"
        buildChips(groups)
        shown = base.filter { c ->
            (group == "全部" || c.group == group) &&
                (q.isEmpty() || (c.name + " " + c.group).lowercase().contains(q)) &&
                !(hideBad.isChecked && chStatus(c) == 0)
        }
        adapter.notifyDataSetChanged()
        tabs[0].text = "全部 ${chans.size}"
        tabs[1].text = "收藏 ${fav.size}"
        tabs[2].text = "最近 ${recent.size}"
        for (i in tabs.indices) tabs[i].setTextColor(if (i == tab) accent else dimColor)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildChips(groups: List<String>) {
        chipsBox.removeAllViews()
        for (g in groups) {
            val b = Button(this)
            b.text = g
            b.isAllCaps = false
            b.minWidth = 0
            b.minimumWidth = 0
            val selected = g == group
            b.setTextColor(if (selected) Color.parseColor("#04251B") else dimColor)
            b.setBackgroundColor(if (selected) accent else Color.parseColor("#142033"))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36))
            lp.setMargins(dp(4), dp(2), dp(4), dp(2))
            b.layoutParams = lp
            b.setOnClickListener {
                group = g
                render()
            }
            chipsBox.addView(b)
        }
    }

    private fun toggleFav(c: Channel) {
        if (!fav.remove(c.key)) fav.add(c.key)
        store.saveStrings("fav", fav)
        render()
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView
                ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_channel, parent, false)
            val c = shown[position]
            val dot = v.findViewById<TextView>(R.id.dot)
            val name = v.findViewById<TextView>(R.id.name)
            val sub = v.findViewById<TextView>(R.id.sub)
            val star = v.findViewById<TextView>(R.id.star)
            name.text = c.name
            name.setTextColor(if (c.key == cur?.key) accent else textColor)
            sub.text = if (c.sources.size > 1) c.group + " · " + c.sources.size + " 个源" else c.group
            val st = chStatus(c)
            dot.setTextColor(
                when (st) {
                    1 -> accent
                    0 -> badColor
                    else -> Color.parseColor("#33425E")
                }
            )
            star.setTextColor(if (fav.contains(c.key)) starColor else Color.parseColor("#33425E"))
            star.setOnClickListener { toggleFav(c) }
            return v
        }
    }

    /* ---------------- 导入 ---------------- */

    private fun showImport() {
        val et = EditText(this)
        et.hint = "列表地址 https://… 或直接粘贴 M3U 内容"
        et.setTextColor(Color.WHITE)
        et.setHintTextColor(dimColor)
        et.minLines = 3
        et.gravity = Gravity.TOP
        et.setPadding(dp(20), dp(8), dp(20), dp(8))
        AlertDialog.Builder(this)
            .setTitle("导入频道源")
            .setView(et)
            .setPositiveButton("加载") { _, _ -> importFrom(listOf(et.text.toString().trim())) }
            .setNeutralButton("IPTV-API") { _, _ -> importFrom(listOf(PRESET_IPTV_API_1, PRESET_IPTV_API_2)) }
            .setNegativeButton("直播中国") { _, _ -> importFrom(listOf(PRESET_ZBDS)) }
            .show()
    }

    private fun importFrom(srcs: List<String>) {
        if (srcs.firstOrNull().isNullOrEmpty()) return
        infoView.text = "加载中…"
        ioPool.execute {
            var text: String? = null
            var err = ""
            for (s in srcs) {
                try {
                    text = if (s.startsWith("http://", true) || s.startsWith("https://", true)) Net.text(s) else s
                    break
                } catch (e: Exception) {
                    err = e.message ?: e.javaClass.simpleName
                }
            }
            val t = text
            ui.post {
                if (t == null) {
                    infoView.text = "读取失败：$err"
                } else {
                    addRaws(Lists.parse(t))
                }
            }
        }
    }

    private fun addRaws(list: List<Raw>) {
        if (list.isEmpty()) {
            infoView.text = "没有解析到可用频道"
            return
        }
        val have = imported.map { it.url }.toHashSet()
        val fresh = list.filter { !have.contains(it.url) }
        imported = imported + fresh
        store.saveImported(imported)
        rebuild()
        infoView.text = "解析 ${list.size} 个，新增 ${fresh.size} 个。建议点“测活”挑出能播的。"
    }

    /* ---------------- 测活 ---------------- */

    private fun probeAll() {
        if (probing) {
            probing = false
            return
        }
        val todo = ArrayList(shown)
        if (todo.isEmpty()) return
        probing = true
        btnProbe.text = "停止"
        val total = todo.size
        val next = AtomicInteger(0)
        val done = AtomicInteger(0)
        val live = AtomicInteger(8)
        for (w in 0 until 8) {
            probePool.execute {
                while (probing) {
                    val i = next.getAndIncrement()
                    if (i >= total) break
                    for (u in todo[i].sources) {
                        val ok = Net.probe(u)
                        status[u] = if (ok) 1 else 0
                        if (ok) break
                    }
                    val n = done.incrementAndGet()
                    if (n % 8 == 0 || n == total) {
                        ui.post {
                            infoView.text = "测活 $n/$total"
                            adapter.notifyDataSetChanged()
                        }
                    }
                }
                if (live.decrementAndGet() == 0) ui.post { finishProbe(todo) }
            }
        }
    }

    private fun finishProbe(todo: List<Channel>) {
        probing = false
        btnProbe.text = "测活"
        store.saveStatus(status)
        val ok = todo.count { chStatus(it) == 1 }
        hideBad.isChecked = true
        render()
        infoView.text = "测活完成：可用 $ok / ${todo.size}（已隐藏失效频道）"
    }

    /* ---------------- 界面与全屏 ---------------- */

    private fun setupUi() {
        adapter = ChannelAdapter()
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ ->
            val c = shown.getOrNull(pos)
            if (c != null) play(c)
        }
        for (i in tabs.indices) {
            tabs[i].setOnClickListener {
                tab = i
                group = "全部"
                render()
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                render()
            }
        })
        hideBad.setOnCheckedChangeListener { _, _ -> render() }
        findViewById<Button>(R.id.btnImport).setOnClickListener { showImport() }
        btnProbe.setOnClickListener { probeAll() }
        findViewById<Button>(R.id.btnPrev).setOnClickListener { step(-1) }
        findViewById<Button>(R.id.btnNext).setOnClickListener { step(1) }
        findViewById<Button>(R.id.btnSwitch).setOnClickListener { switchSource() }
        ratio = store.loadInt("ratio", 0).coerceIn(0, 2)
        applyRatio()
        btnRatio.setOnClickListener {
            ratio = (ratio + 1) % 3
            store.saveInt("ratio", ratio)
            applyRatio()
        }
        findViewById<Button>(R.id.btnFull).setOnClickListener { toggleFullscreen() }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun applyLayout() {
        val land = isLandscape()
        panel.visibility = if (land) View.GONE else View.VISIBLE
        val lp = playerBox.layoutParams as LinearLayout.LayoutParams
        if (land) {
            lp.height = 0
            lp.weight = 1f
        } else {
            lp.height = resources.displayMetrics.widthPixels * 9 / 16
            lp.weight = 0f
        }
        playerBox.layoutParams = lp
        applyImmersive(land)
    }

    private fun currentBrightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0f) return b
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) {
            0.5f
        }
    }

    private fun setupGestures() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        playerView.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gDownX = e.x
                    gDownY = e.y
                    gMode = 0
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = gDownY - e.y
                    val dx = e.x - gDownX
                    if (gMode == 0 && Math.abs(dy) > slop * 2 && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                        gMode = if (gDownX < v.width / 2f) 1 else 2
                        gStartBright = currentBrightness()
                        gStartVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        gDownY = e.y
                        playerView.hideController()
                    }
                    if (gMode != 0) {
                        applyGesture(gDownY - e.y, v.height)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val was = gMode != 0
                    gMode = 0
                    if (was) {
                        ui.removeCallbacks(gHideHud)
                        ui.postDelayed(gHideHud, 700)
                    }
                    was
                }
                else -> false
            }
        }
    }

    private fun applyGesture(dy: Float, h: Int) {
        val frac = dy / (h * 0.75f) // 滑过画面约 3/4 的高度，变化 100%
        if (gMode == 1) {
            val b = (gStartBright + frac).coerceIn(0.02f, 1f)
            val a = window.attributes
            a.screenBrightness = b
            window.attributes = a
            showHud("亮度 " + Math.round(b * 100) + "%")
        } else {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val v = Math.round(gStartVol + frac * max).coerceIn(0, max)
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
            } catch (e: SecurityException) {
                // 部分手机在勿扰模式下不允许调节，忽略
            }
            showHud("音量 " + Math.round(v * 100f / max) + "%")
        }
    }

    private fun showHud(t: String) {
        ui.removeCallbacks(gHideHud)
        hudView.text = t
        hudView.visibility = View.VISIBLE
    }

    private fun applyRatio() {
        playerView.resizeMode = ratioModes[ratio]
        btnRatio.text = "画面·" + ratioNames[ratio]
    }

    @Suppress("DEPRECATION")
    private fun applyImmersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController
            if (c != null) {
                val bars = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
                if (on) {
                    c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    c.hide(bars)
                } else {
                    c.show(bars)
                }
            }
        } else {
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun toggleFullscreen() {
        if (isLandscape()) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            ui.postDelayed({ requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }, 1200)
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayout()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isLandscape()) toggleFullscreen() else super.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        if (cur != null) player.playWhenReady = true
    }

    override fun onStop() {
        super.onStop()
        player.playWhenReady = false
    }

    override fun onDestroy() {
        probing = false
        timeoutR?.let { ui.removeCallbacks(it) }
        player.release()
        ioPool.shutdownNow()
        probePool.shutdownNow()
        super.onDestroy()
    }
}
