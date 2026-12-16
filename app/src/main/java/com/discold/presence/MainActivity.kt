package com.discold.presence

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var wallpaperView: ImageView
    private lateinit var scrim: View
    private lateinit var host: FrameLayout
    private lateinit var navBar: LinearLayout
    private val handler = Handler(Looper.getMainLooper())

    private var tab = "home"
    private var statsRange = 1
    private var timerView: TextView? = null
    private var shownPkg: String? = null

    private val ticker = object : Runnable {
        override fun run() {
            onTick()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store(this)
        window.statusBarColor = 0
        window.navigationBarColor = 0

        val root = FrameLayout(this)
        wallpaperView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        scrim = View(this).apply { setBackgroundColor(0xB0000000.toInt()); visibility = View.GONE }
        root.addView(wallpaperView, FrameLayout.LayoutParams(-1, -1))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        host = FrameLayout(this)
        column.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.glass(32, 0xB3101218.toInt(), C.STROKE)
            setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
            elevation = ui.dp(8).toFloat()
        }
        column.addView(navBar, LinearLayout.LayoutParams(-1, ui.dp(68)).apply {
            setMargins(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(12))
        })
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            column.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)

        applyWallpaper()
        buildNav()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        show("home")
    }

    private fun syncNow() {
        if (store.trackingOn && hasUsageAccess()) {
            try { Engine.sync(this) } catch (_: Exception) { }
        }
    }

    override fun onResume() {
        super.onResume()
        syncNow()
        ensureService()
        show(tab)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        show(tab)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val ok = when (requestCode) {
            REQ_AVATAR -> Images.import(this, uri, File(filesDir, "avatar.jpg"), 512, true)
            REQ_WALLPAPER -> Images.import(this, uri, File(filesDir, "wallpaper.jpg"), 1600, false)
            else -> return
        }
        if (!ok) toast("Could not read that image")
        applyWallpaper()
        show(tab)
    }

    // ---------- plumbing ----------

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName
        )
        return mode == android.app.AppOpsManager.MODE_ALLOWED
    }

    private fun ensureService() {
        val i = Intent(this, TrackerService::class.java)
        try {
            if (store.trackingOn && hasUsageAccess()) {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            } else {
                stopService(i)
            }
        } catch (_: Exception) {
        }
    }

    private fun applyWallpaper() {
        val f = File(filesDir, "wallpaper.jpg")
        val bmp = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        if (bmp != null) {
            wallpaperView.setImageBitmap(bmp)
            scrim.setBackgroundColor((store.wpDim * 255 / 100) shl 24)
            scrim.visibility = View.VISIBLE
        } else {
            wallpaperView.setImageDrawable(ui.background(store.wpPreset))
            scrim.visibility = View.GONE
        }
    }

    private fun avatarBitmap(): Bitmap {
        val f = File(filesDir, "avatar.jpg")
        val b = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        if (b != null) return b
        val size = 256
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(), 0xFF8B97FF.toInt(), 0xFFC58BFF.toInt(),
            android.graphics.Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        val t = Paint(Paint.ANTI_ALIAS_FLAG)
        t.color = C.DARK
        t.textSize = size * 0.5f
        t.typeface = Typeface.DEFAULT_BOLD
        t.textAlign = Paint.Align.CENTER
        val letter = store.displayName.trim().take(1).uppercase(Locale.getDefault()).ifEmpty { "D" }
        c.drawText(letter, size / 2f, size / 2f + t.textSize * 0.35f, t)
        return out
    }

    private fun pick(code: Int) {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(i, "Choose image"), code)
    }

    // ---------- navigation ----------

    private val navItems = listOf(
        Triple("home", "Home", R.drawable.ic_nav_home),
        Triple("games", "Games", R.drawable.ic_nav_games),
        Triple("stats", "Stats", R.drawable.ic_nav_stats),
        Triple("setup", "Setup", R.drawable.ic_nav_setup)
    )

    private fun buildNav() {
        navBar.removeAllViews()
        for ((key, label, icon) in navItems) {
            val on = tab == key || (key == "home" && (tab == "profile" || tab == "wallpaper"))
            val color = if (on) C.ACCENT else C.MUTED
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                if (on) background = ui.solid(0x338B97FF, 26)
                contentDescription = label
                setOnClickListener { show(key) }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(color)
            }, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
            item.addView(ui.text(label, 11f, color, on).apply { setPadding(0, ui.dp(2), 0, 0) })
            navBar.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(ui.dp(2), 0, ui.dp(2), 0) })
        }
    }

    private fun show(t: String) {
        tab = t
        timerView = null
        shownPkg = null
        host.removeAllViews()
        val v = when (t) {
            "games" -> gamesView()
            "stats" -> statsView()
            "setup" -> setupView()
            "profile" -> profileView()
            "wallpaper" -> wallpaperScreen()
            else -> homeView()
        }
        host.addView(v, FrameLayout.LayoutParams(-1, -1))
        buildNav()
    }

    private var tickCount = 0

    private fun onTick() {
        tickCount++
        if (tickCount % 5 == 0) syncNow()
        if (tab != "home") return
        if (store.curPkg != shownPkg) { show("home"); return }
        if (store.curPkg != null) timerView?.text = clock(System.currentTimeMillis() - store.curStart)
    }

    private fun page(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(24))
    }

    private fun scroll(content: View): ScrollView =
        ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(content) }

    private fun title(s: String, sub: String? = null): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ui.text(s, 28f, C.TEXT, true))
        if (sub != null) addView(ui.text(sub, 14f, C.MUTED).apply { setPadding(0, ui.dp(6), 0, 0) })
    }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, ui.dp(h)) }

    // ---------- formatting ----------

    private fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun dur(ms: Long): String {
        val m = ms / 60_000
        if (ms < 60_000) return "${ms / 1000}s"
        val h = m / 60
        return if (h > 0) String.format(Locale.US, "%dh %02dm", h, m % 60) else "${m}m"
    }

    private fun midnight(daysAgo: Int = 0): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return c.timeInMillis
    }

    private fun whenText(start: Long): String {
        val tm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(start))
        return when {
            start >= midnight() -> "Today, $tm"
            start >= midnight(1) -> "Yesterday, $tm"
            else -> SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(start))
        }
    }

    private fun allSessions(): List<Session> {
        val list = ArrayList(store.sessions())
        val cur = store.curPkg
        if (cur != null) list.add(Session(cur, store.curName, store.curStart, System.currentTimeMillis()))
        return list
    }

    private fun overlap(s: Session, a: Long, b: Long): Long = maxOf(0L, minOf(s.end, b) - maxOf(s.start, a))

    private fun total(list: List<Session>, a: Long, b: Long): Long = list.sumOf { overlap(it, a, b) }

    // ---------- Home ----------

    private fun homeView(): View {
        val col = page()
        val sessions = allSessions()
        val now = System.currentTimeMillis()

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val av = ui.avatar(46).apply {
            setImageBitmap(avatarBitmap())
            contentDescription = "Open profile"
            setOnClickListener { show("profile") }
        }
        header.addView(av)
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, 0, 0) }
        names.addView(ui.text(store.displayName, 18f, C.TEXT, true))
        names.addView(ui.text("Your games, your presence", 12f, C.MUTED))
        header.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(
            if (store.trackingOn) ui.pill("Tracking on", C.GREEN, 0x331F6B45) else ui.pill("Paused", C.AMBER, 0x33F6B26B)
        )
        col.addView(header)
        col.addView(space(14))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(ui.ghost("Profile") { show("profile") }, LinearLayout.LayoutParams(0, ui.dp(44), 1f).apply { rightMargin = ui.dp(8) })
        chips.addView(ui.ghost("Wallpaper") { show("wallpaper") }, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
        col.addView(chips)
        col.addView(space(16))

        if (!hasUsageAccess()) {
            val warn = ui.card(18, 14)
            warn.addView(ui.text("Usage Access is off", 15f, C.AMBER, true))
            warn.addView(ui.text("Discold needs it to see which game is open.", 13f, C.MUTED).apply { setPadding(0, ui.dp(4), 0, ui.dp(10)) })
            warn.addView(ui.primary("Open settings") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
            col.addView(warn, ui.lp(bottom = 14))
        }

        val now_ = ui.card(24, 20)
        val curPkg = store.curPkg
        shownPkg = curPkg
        now_.addView(ui.text("NOW PLAYING", 12f, C.MUTED, true))
        if (curPkg != null) {
            now_.addView(ui.text(store.curName, 26f, C.TEXT, true).apply { setPadding(0, ui.dp(10), 0, 0) })
            val tv = ui.text(clock(now - store.curStart), 40f, C.TEXT, true).apply { setPadding(0, ui.dp(6), 0, 0) }
            timerView = tv
            now_.addView(tv)
            now_.addView(ui.text("Discord would show: Playing ${store.curName}", 13f, C.MUTED).apply { setPadding(0, ui.dp(6), 0, ui.dp(14)) })
            now_.addView(ui.primary("Copy status text") {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("status", "Playing ${store.curName} for ${dur(System.currentTimeMillis() - store.curStart)}"))
                toast("Copied")
            })
        } else {
            now_.addView(ui.text("Nothing right now", 22f, C.TEXT, true).apply { setPadding(0, ui.dp(10), 0, 0) })
            now_.addView(
                ui.text(
                    if (store.tracked.isEmpty()) "Switch on your games in the Games tab, then open one."
                    else "Open one of your ${store.tracked.size} tracked games and it shows up here.", 13f, C.MUTED
                ).apply { setPadding(0, ui.dp(6), 0, ui.dp(14)) }
            )
            now_.addView(ui.primary("Choose games") { show("games") })
        }
        now_.addView(space(8))
        now_.addView(ui.ghost(if (store.trackingOn) "Pause tracking" else "Resume tracking") {
            store.trackingOn = !store.trackingOn
            if (store.trackingOn) Engine.resume(this) else Engine.pause(this)
            ensureService()
            show("home")
        })
        col.addView(now_)
        col.addView(space(14))

        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tile(label: String, value: String, last: Boolean) {
            val c = ui.card(16, 14)
            c.addView(ui.text(label, 12f, C.MUTED))
            c.addView(ui.text(value, 17f, C.TEXT, true).apply { setPadding(0, ui.dp(4), 0, 0) })
            tiles.addView(c, LinearLayout.LayoutParams(0, -2, 1f).apply { if (!last) rightMargin = ui.dp(10) })
        }
        tile("Today", dur(total(sessions, midnight(), now)), false)
        tile("This week", dur(total(sessions, midnight(6), now)), false)
        tile("Games", "${store.tracked.size} on", true)
        col.addView(tiles)
        col.addView(space(18))

        col.addView(ui.text("Recent sessions", 16f, C.TEXT, true))
        col.addView(space(8))
        val recent = sessions.sortedByDescending { it.start }.take(5)
        val list = ui.card(18, 4)
        if (recent.isEmpty()) {
            list.addView(ui.text("No sessions yet.", 14f, C.MUTED).apply { setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12)) })
        }
        for (s in recent) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12)) }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(ui.text(s.name, 15f, C.TEXT, true))
            left.addView(ui.text(if (s.pkg == store.curPkg && s.start == store.curStart) "Now" else whenText(s.start), 12f, C.MUTED))
            row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ui.text(dur(s.end - s.start), 15f, C.TEXT, true))
            list.addView(row)
        }
        col.addView(list)
        return scroll(col)
    }

    // ---------- Games ----------

    private data class App(val pkg: String, val label: String)

    private val suggested = setOf(
        "com.mojang.minecraftpe", "com.mobile.legends", "com.mihoyo.genshinimpact", "com.roblox.client",
        "com.dts.freefireth", "com.supercell.clashroyale", "com.supercell.clashofclans", "com.tencent.ig",
        "org.levimc.launcher", "com.activision.callofduty.shooter", "com.miHoYo.hkrpg", "com.kiloo.subwaysurf"
    )

    private fun loadApps(): List<App> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val seen = HashSet<String>()
        val out = ArrayList<App>()
        for (ri in packageManager.queryIntentActivities(i, 0)) {
            val p = ri.activityInfo.packageName
            if (p == packageName || !seen.add(p)) continue
            out.add(App(p, ri.loadLabel(packageManager).toString()))
        }
        val tracked = store.tracked
        return out.sortedWith(
            compareBy<App>({ if (it.pkg in tracked) 0 else if (it.pkg in suggested) 1 else 2 }, { it.label.lowercase(Locale.getDefault()) })
        )
    }

    private fun input(hintText: String, value: String = ""): EditText = EditText(this).apply {
        setText(value)
        hint = hintText
        setTextColor(C.TEXT)
        setHintTextColor(C.MUTED)
        textSize = 15f
        setSingleLine(true)
        background = ui.glass(14)
        setPadding(ui.dp(14), 0, ui.dp(14), 0)
        minimumHeight = ui.dp(48)
    }

    private fun gamesView(): View {
        val col = page()
        col.addView(title("Games", "Switch on the apps that count as games. Only those are tracked."))
        col.addView(space(14))
        val search = input("Search installed apps")
        col.addView(search, ui.lp(h = ui.dp(48)))
        col.addView(space(10))

        val all = loadApps()
        var shown: List<App> = all
        val lv = ListView(this).apply {
            divider = null
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
        }
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val app = shown[position]
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.glass(16)
                    setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                    layoutParams = AbsListViewLp()
                }
                val icon = ImageView(this@MainActivity).apply {
                    try { setImageDrawable(packageManager.getApplicationIcon(app.pkg)) } catch (_: Exception) { }
                }
                row.addView(icon, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
                val names = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, ui.dp(8), 0) }
                names.addView(ui.text(app.label, 15f, C.TEXT, true).apply { setSingleLine(true) })
                names.addView(ui.text(app.pkg, 11f, C.MUTED).apply { setSingleLine(true) })
                row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
                val sw = Switch(this@MainActivity).apply {
                    isChecked = app.pkg in store.tracked
                    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                    thumbTintList = ColorStateList(states, intArrayOf(C.DARK, C.TEXT))
                    trackTintList = ColorStateList(states, intArrayOf(C.ACCENT, 0xFF3A3D4C.toInt()))
                    contentDescription = "Track ${app.label}"
                    setOnCheckedChangeListener { _, on ->
                        val s = store.tracked.toMutableSet()
                        if (on) s.add(app.pkg) else s.remove(app.pkg)
                        store.tracked = s
                    }
                }
                row.addView(sw)
                return row
            }
        }
        lv.adapter = adapter
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase(Locale.getDefault()) ?: ""
                shown = if (q.isEmpty()) all else all.filter { it.label.lowercase(Locale.getDefault()).contains(q) || it.pkg.contains(q) }
                adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        col.addView(lv, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    @Suppress("FunctionName")
    private fun AbsListViewLp() = android.widget.AbsListView.LayoutParams(-1, -2)

    // ---------- Stats ----------

    private fun statsView(): View {
        val col = page()
        col.addView(title("Stats"))
        col.addView(space(14))

        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.glass(14)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
        }
        listOf("Day", "Week", "Month").forEachIndexed { idx, label ->
            val on = idx == statsRange
            val t = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (on) C.DARK else C.MUTED)
                if (on) background = ui.solid(C.ACCENT, 10)
                setOnClickListener { statsRange = idx; show("stats") }
            }
            seg.addView(t, LinearLayout.LayoutParams(0, ui.dp(40), 1f))
        }
        col.addView(seg)
        col.addView(space(14))

        val sessions = allSessions()
        val now = System.currentTimeMillis()
        val count: Int
        val bucket: Long
        val start: Long
        when (statsRange) {
            0 -> { count = 24; bucket = 3600_000L; start = midnight() }
            1 -> { count = 7; bucket = 86_400_000L; start = midnight(6) }
            else -> { count = 30; bucket = 86_400_000L; start = midnight(29) }
        }
        val barValues = DoubleArray(count)
        val barLabels = ArrayList<String>()
        val c = Calendar.getInstance()
        for (i in 0 until count) {
            val a = start + i * bucket
            barValues[i] = total(sessions, a, a + bucket) / 3600_000.0
            c.timeInMillis = a
            barLabels.add(
                when (statsRange) {
                    0 -> if (i % 6 == 0) String.format(Locale.US, "%02d", i) else ""
                    1 -> SimpleDateFormat("EEE", Locale.getDefault()).format(c.time)
                    else -> if (i % 5 == 0) c.get(Calendar.DAY_OF_MONTH).toString() else ""
                }
            )
        }
        val rangeTotal = total(sessions, start, now)

        val card = ui.card(22, 18)
        card.addView(ui.text(listOf("Total today", "Total, last 7 days", "Total, last 30 days")[statsRange], 13f, C.MUTED))
        card.addView(ui.text(dur(rangeTotal), 34f, C.TEXT, true).apply { setPadding(0, ui.dp(4), 0, ui.dp(12)) })
        val chart = BarChart(this).apply {
            values = barValues
            labels = barLabels
            highlight = count - 1
            contentDescription = "Playtime chart"
        }
        card.addView(chart, ui.lp(h = ui.dp(150)))
        col.addView(card)
        col.addView(space(16))

        col.addView(ui.text("By game", 16f, C.TEXT, true))
        col.addView(space(8))
        val per = LinkedHashMap<String, Long>()
        for (s in sessions) {
            val o = overlap(s, start, now)
            if (o > 0) per[s.name] = (per[s.name] ?: 0L) + o
        }
        val sorted = per.entries.sortedByDescending { it.value }
        val list = ui.card(18, 6)
        if (sorted.isEmpty()) list.addView(ui.text("Nothing recorded in this range.", 14f, C.MUTED).apply { setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)) })
        val max = (sorted.firstOrNull()?.value ?: 1L).toFloat()
        for (e in sorted) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)) }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            top.addView(ui.text(e.key, 15f, C.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(ui.text(dur(e.value), 15f, C.TEXT, true))
            row.addView(top)
            val track = FrameLayout(this).apply { background = ui.solid(0x22FFFFFF, 3) }
            val fill = View(this).apply { background = ui.solid(C.ACCENT, 3) }
            track.addView(fill, FrameLayout.LayoutParams(0, ui.dp(6)))
            track.post { fill.layoutParams = FrameLayout.LayoutParams((track.width * (e.value / max)).toInt().coerceAtLeast(ui.dp(6)), ui.dp(6)) }
            row.addView(track, ui.lp(h = ui.dp(6), top = 8))
            list.addView(row)
        }
        col.addView(list)
        return scroll(col)
    }

    // ---------- Setup ----------

    private fun statusCard(name: String, desc: String, status: String, color: Int, action: String? = null, run: (() -> Unit)? = null): View {
        val c = ui.card(18, 14)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        l.addView(ui.text(name, 15f, C.TEXT, true))
        l.addView(ui.text(desc, 13f, C.MUTED).apply { setPadding(0, ui.dp(2), ui.dp(8), 0) })
        top.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(ui.text(status, 13f, color, true))
        c.addView(top)
        if (action != null && run != null) {
            c.addView(ui.ghost(action) { run() }, ui.lp(top = 10))
        }
        return c
    }

    private fun setupView(): View {
        val col = page()
        col.addView(title("Setup", "Make sure the tracker can keep running."))
        col.addView(space(14))

        val usage = hasUsageAccess()
        val ago = (System.currentTimeMillis() - store.lastSync) / 1000
        val alive = store.trackingOn && usage && store.lastSync > 0 && ago < 30
        col.addView(
            statusCard("Tracker", if (!store.trackingOn) "Paused from the Home screen"
                else if (store.lastSync == 0L) "Has not run yet"
                else "Last check $ago s ago. If it stops, Discold catches up when you open it.",
                if (alive) "Running" else if (store.trackingOn) "Idle" else "Paused",
                if (alive) C.GREEN else C.AMBER), ui.lp(bottom = 10)
        )
        col.addView(
            statusCard("Usage Access", "Lets Discold see which game is open", if (usage) "Granted" else "Off",
                if (usage) C.GREEN else C.AMBER, if (usage) null else "Open settings"
            ) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, ui.lp(bottom = 10)
        )

        if (Build.VERSION.SDK_INT >= 33) {
            val ok = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            col.addView(
                statusCard("Notifications", "Needed to show the tracking notification", if (ok) "Granted" else "Off",
                    if (ok) C.GREEN else C.AMBER, if (ok) null else "Allow"
                ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10) }, ui.lp(bottom = 10)
            )
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val battery = pm.isIgnoringBatteryOptimizations(packageName)
        col.addView(
            statusCard("Battery", "Stop the phone from closing Discold in the background", if (battery) "Unrestricted" else "Restricted",
                if (battery) C.GREEN else C.AMBER, if (battery) null else "Open battery settings"
            ) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, ui.lp(bottom = 10)
        )

        val discord = try { packageManager.getPackageInfo("com.discord", 0); true } catch (_: Exception) { false }
        col.addView(
            statusCard("Discord app", "Installed on this phone", if (discord) "Found" else "Not found",
                if (discord) C.GREEN else C.AMBER), ui.lp(bottom = 10)
        )

        val appCard = ui.card(18, 14)
        appCard.addView(ui.text("Your Discord application ID", 15f, C.TEXT, true))
        appCard.addView(ui.text("Create an app in the Discord Developer Portal and paste its ID. Saved on this phone only.", 13f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, ui.dp(10)) })
        val id = input("Application ID", store.appId)
        appCard.addView(id, ui.lp(h = ui.dp(48)))
        appCard.addView(ui.primary("Save") { store.appId = id.text.toString().trim(); toast("Saved") }, ui.lp(top = 10))
        col.addView(appCard, ui.lp(bottom = 10))

        col.addView(
            statusCard("Discord presence", "Not included in this build yet. The tracker, stats and Copy status text already work.", "Soon", C.AMBER),
            ui.lp(bottom = 10)
        )

        col.addView(ui.ghost("Clear session history") { store.clearHistory(); toast("History cleared") }, ui.lp(top = 6))
        return scroll(col)
    }

    // ---------- Profile ----------

    private fun profileView(): View {
        val col = page()
        val back = ui.ghost("Back") { show("home") }
        col.addView(back, ui.lp(w = ui.dp(96)))
        col.addView(space(14))

        val card = ui.card(24, 22)
        card.gravity = Gravity.CENTER_HORIZONTAL
        val av = ui.avatar(112).apply { setImageBitmap(avatarBitmap()); contentDescription = "Profile photo" }
        card.addView(av)
        card.addView(ui.text(store.displayName, 22f, C.TEXT, true).apply { setPadding(0, ui.dp(12), 0, 0) })
        card.addView(ui.text("Shown on the Home screen of this app", 13f, C.MUTED).apply { setPadding(0, ui.dp(4), 0, 0) })
        col.addView(card)
        col.addView(space(16))

        col.addView(ui.text("DISPLAY NAME", 12f, C.MUTED, true))
        col.addView(space(6))
        val name = input("Your name", store.displayName)
        col.addView(name, ui.lp(h = ui.dp(48)))
        col.addView(ui.ghost("Save name") {
            val n = name.text.toString().trim()
            if (n.isNotEmpty()) { store.displayName = n; show("profile") }
        }, ui.lp(top = 10))
        col.addView(space(16))

        col.addView(ui.primary("Choose photo from gallery") { pick(REQ_AVATAR) }, ui.lp(bottom = 10))
        col.addView(ui.ghost("Wallpaper") { show("wallpaper") }, ui.lp(bottom = 10))
        col.addView(ui.ghost("Reset photo and wallpaper") {
            File(filesDir, "avatar.jpg").delete()
            File(filesDir, "wallpaper.jpg").delete()
            applyWallpaper()
            show("profile")
        })
        col.addView(ui.text("Photos stay on your phone and are only used inside this app. They are not uploaded to Discord.", 12f, C.MUTED).apply { setPadding(0, ui.dp(14), 0, 0) })
        return scroll(col)
    }

    private fun wallpaperScreen(): View {
        val col = page()
        col.addView(ui.ghost("Back") { show("home") }, ui.lp(w = ui.dp(96)))
        col.addView(space(14))
        col.addView(title("Wallpaper", "Pick a style or use your own photo."))
        col.addView(space(16))

        val custom = File(filesDir, "wallpaper.jpg").exists()
        val names = listOf("Violet", "Ocean", "Sunset", "Forest", "Black")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in names.indices) {
            val selected = !custom && store.wpPreset == i
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val sw = View(this).apply {
                background = ui.background(i)
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, ui.dp(14).toFloat())
                    }
                }
                contentDescription = names[i] + " wallpaper"
                setOnClickListener {
                    File(filesDir, "wallpaper.jpg").delete()
                    store.wpPreset = i
                    applyWallpaper()
                    show("wallpaper")
                }
            }
            val frame = FrameLayout(this).apply {
                background = ui.glass(16, 0, if (selected) C.ACCENT else C.STROKE)
                setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
                addView(sw, FrameLayout.LayoutParams(-1, -1))
            }
            cell.addView(frame, LinearLayout.LayoutParams(-1, ui.dp(88)))
            cell.addView(ui.text(names[i], 12f, if (selected) C.ACCENT else C.MUTED, selected).apply { setPadding(0, ui.dp(6), 0, 0) })
            row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i < names.size - 1) rightMargin = ui.dp(8) })
        }
        col.addView(row)
        col.addView(space(20))

        val card = ui.card(20, 16)
        card.addView(ui.text("Your own photo", 15f, C.TEXT, true))
        card.addView(ui.text("Stays on your phone. Not uploaded anywhere.", 13f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, ui.dp(12)) })
        card.addView(ui.primary("Choose from gallery") { pick(REQ_WALLPAPER) })
        if (custom) {
            card.addView(ui.text("Darkness (keeps text readable)", 13f, C.MUTED).apply { setPadding(0, ui.dp(16), 0, ui.dp(4)) })
            val bar = android.widget.SeekBar(this).apply {
                max = 85
                progress = store.wpDim
                progressTintList = ColorStateList.valueOf(C.ACCENT)
                thumbTintList = ColorStateList.valueOf(C.ACCENT)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        store.wpDim = p
                        scrim.setBackgroundColor((p * 255 / 100) shl 24)
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            }
            card.addView(bar)
            card.addView(ui.ghost("Remove my photo") {
                File(filesDir, "wallpaper.jpg").delete()
                applyWallpaper()
                show("wallpaper")
            }, ui.lp(top = 12))
        }
        col.addView(card)
        return scroll(col)
    }

    companion object {
        const val REQ_AVATAR = 1
        const val REQ_WALLPAPER = 2
    }
}
