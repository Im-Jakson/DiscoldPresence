package com.discold.presence

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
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
    private var gamesFilter = 0
    private var timerView: TextView? = null
    private var shownPkg: String? = null
    private var tickCount = 0

    private val parents = mapOf("appearance" to "settings", "permissions" to "settings", "discord" to "settings")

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
        Presence.attach(this)
        window.statusBarColor = 0
        window.navigationBarColor = 0

        val root = FrameLayout(this)
        wallpaperView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        scrim = View(this).apply { visibility = View.GONE }
        root.addView(wallpaperView, FrameLayout.LayoutParams(-1, -1))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        host = FrameLayout(this)
        column.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.glass(34, 0xB8101218.toInt(), C.STROKE)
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val p = parents[tab]
        if (p != null) show(p) else super.onBackPressed()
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

    private fun notifGranted(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** OK when the system does not restrict background work. realme/ColorOS uses its own "Allow background usage" switch, so we check both. */
    private fun batteryOk(): Boolean {
        val ignoring = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val restricted = if (Build.VERSION.SDK_INT >= 28)
            (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isBackgroundRestricted else false
        return ignoring || !restricted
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

    private fun restartService() {
        try { stopService(Intent(this, TrackerService::class.java)) } catch (_: Exception) { }
        ensureService()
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
        Triple("settings", "Settings", R.drawable.ic_nav_settings)
    )

    private fun buildNav() {
        navBar.removeAllViews()
        val active = parents[tab] ?: tab
        for ((key, label, icon) in navItems) {
            val on = active == key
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
            item.addView(ui.text(label, 11f, color, on).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(2), 0, 0) })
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
            "settings" -> settingsView()
            "appearance" -> appearanceView()
            "permissions" -> permissionsView()
            "discord" -> discordView()
            else -> homeView()
        }
        host.addView(v, FrameLayout.LayoutParams(-1, -1))
        buildNav()
    }

    private fun onTick() {
        tickCount++
        if (tickCount % 5 == 0) syncNow()
        if (tab != "home") return
        if (store.curPkg != shownPkg) { show("home"); return }
        if (store.curPkg != null) timerView?.text = clock(System.currentTimeMillis() - store.curStart)
    }

    // ---------- shared building blocks ----------

    private fun page(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(16))
    }

    private fun scroll(content: View): ScrollView =
        ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(content) }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, ui.dp(h)) }

    private fun heading(s: String, sub: String? = null): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ui.text(s, 28f, C.TEXT, true))
        if (sub != null) addView(ui.text(sub, 14f, C.MUTED).apply { setPadding(0, ui.dp(6), 0, 0) })
    }

    private fun backHeader(titleText: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val b = FrameLayout(this@MainActivity).apply {
            background = ui.glass(20)
            contentDescription = "Back"
            setOnClickListener { show(parents[tab] ?: "home") }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_chevron)
                    rotation = 180f
                    imageTintList = ColorStateList.valueOf(C.TEXT)
                }, FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER)
            )
        }
        addView(b, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
        addView(ui.text(titleText, 22f, C.TEXT, true).apply { setPadding(ui.dp(12), 0, 0, 0) })
    }

    private fun sectionLabel(s: String): TextView =
        ui.text(s, 12f, C.MUTED, true).apply { setPadding(ui.dp(4), ui.dp(16), 0, ui.dp(8)); letterSpacing = 0.1f }

    private fun chevron(): ImageView = ImageView(this).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(C.MUTED)
        layoutParams = LinearLayout.LayoutParams(ui.dp(20), ui.dp(20))
    }

    private fun valueChevron(s: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(ui.text(s, 14f, C.MUTED))
        addView(chevron())
    }

    private fun chipRow(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for (v in views) addView(v)
    }

    private fun iconTile(res: Int, sizeDp: Int = 34, iconDp: Int = 20, radius: Int = 11): FrameLayout =
        FrameLayout(this).apply {
            background = ui.solid(0x2E8B97FF, radius)
            addView(
                ImageView(this@MainActivity).apply {
                    setImageResource(res)
                    imageTintList = ColorStateList.valueOf(C.ACCENT)
                }, FrameLayout.LayoutParams(ui.dp(iconDp), ui.dp(iconDp), Gravity.CENTER)
            )
            layoutParams = LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
        }

    private fun letterTile(letter: String, sizeDp: Int = 36): TextView =
        ui.text(letter, 16f, C.ACCENT, true).apply {
            gravity = Gravity.CENTER
            background = ui.solid(0x2E8B97FF, 11)
            layoutParams = LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
        }

    private fun rowView(icon: View, titleText: String, sub: String?, right: View?, onClick: (() -> Unit)?): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
            if (onClick != null) setOnClickListener { onClick() }
            addView(icon)
            val t = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, ui.dp(8), 0) }
            t.addView(ui.text(titleText, 15f, C.TEXT, true))
            if (sub != null) t.addView(ui.text(sub, 12f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, 0) })
            addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            if (right != null) addView(right)
        }

    private fun group(rows: List<View>): LinearLayout {
        val g = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.glass(20) }
        rows.forEachIndexed { i, r ->
            g.addView(r)
            if (i < rows.size - 1) g.addView(
                View(this).apply { setBackgroundColor(0x1AFFFFFF) },
                LinearLayout.LayoutParams(-1, 1).apply { leftMargin = ui.dp(14); rightMargin = ui.dp(14) }
            )
        }
        return g
    }

    private fun switchView(on: Boolean, desc: String, change: (Boolean) -> Unit): Switch = Switch(this).apply {
        isChecked = on
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(C.DARK, C.TEXT))
        trackTintList = ColorStateList(states, intArrayOf(C.ACCENT, 0xFF3A3D4C.toInt()))
        contentDescription = desc
        setOnCheckedChangeListener { _, v -> change(v) }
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

    private fun hLp(w: Int = 0, weight: Float = 1f, h: Int = 50) =
        LinearLayout.LayoutParams(w, ui.dp(h), weight)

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

    private fun secText(ms: Long): String = if (ms < 60_000) "${ms / 1000} s" else "${ms / 60_000} min"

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
        header.addView(ui.avatar(48).apply {
            setImageBitmap(avatarBitmap())
            contentDescription = "Profile"
            setOnClickListener { show("appearance") }
        })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, ui.dp(8), 0) }
        names.addView(ui.text(store.displayName, 19f, C.TEXT, true).apply { setSingleLine(true) })
        names.addView(ui.text("Your games, your presence", 13f, C.MUTED))
        header.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(header)
        col.addView(space(16))

        if (!hasUsageAccess()) {
            val warn = ui.card(20, 14)
            warn.addView(ui.text("Usage Access is off", 15f, C.AMBER, true))
            warn.addView(ui.text("Discold needs it to see which game is open.", 13f, C.MUTED).apply { setPadding(0, ui.dp(4), 0, ui.dp(10)) })
            warn.addView(ui.primary("Open settings") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
            col.addView(warn, ui.lp(bottom = 14))
        }

        val hero = ui.card(28, 18)
        val curPkg = store.curPkg
        shownPkg = curPkg
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(iconTile(R.drawable.ic_nav_games, 60, 30, 18))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), 0, 0, 0) }
        val labelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        labelRow.addView(ui.text("NOW PLAYING", 11f, C.MUTED, true).apply { letterSpacing = 0.1f }, LinearLayout.LayoutParams(0, -2, 1f))
        labelRow.addView(
            if (store.trackingOn) ui.pill("Tracking on", C.GREEN, 0x2A6EE7A0) else ui.pill("Paused", C.AMBER, 0x2AF6B26B)
        )
        mid.addView(labelRow)
        mid.addView(
            ui.text(if (curPkg != null) store.curName else "Nothing right now", 19f, C.TEXT, true).apply {
                setSingleLine(true); ellipsize = TextUtils.TruncateAt.END; setPadding(0, ui.dp(4), 0, 0)
            }
        )
        top.addView(mid, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(top)

        if (curPkg != null) {
            val trow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, ui.dp(16), 0, ui.dp(2)) }
            val tv = ui.text(clock(now - store.curStart), 44f, C.TEXT, true)
            timerView = tv
            trow.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            trow.addView(ui.text("since " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(store.curStart)), 13f, C.MUTED).apply { setPadding(0, 0, 0, ui.dp(8)) })
            hero.addView(trow)
            hero.addView(ui.text("Discord would show: Playing ${store.curName}", 13f, C.MUTED).apply { setPadding(0, 0, 0, ui.dp(16)) })
        } else {
            hero.addView(
                ui.text(
                    if (store.tracked.isEmpty()) "Switch on your games in the Games tab, then open one."
                    else "Open one of your ${store.tracked.size} tracked games and it shows up here.", 14f, C.MUTED
                ).apply { setPadding(0, ui.dp(14), 0, ui.dp(16)) }
            )
        }

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (curPkg != null) {
            btns.addView(ui.primary("Copy status") {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("status", "Playing ${store.curName} for ${dur(System.currentTimeMillis() - store.curStart)}"))
                toast("Copied")
            }, hLp(weight = 1.4f).apply { rightMargin = ui.dp(10) })
        } else {
            btns.addView(ui.primary("Choose games") { show("games") }, hLp(weight = 1.4f).apply { rightMargin = ui.dp(10) })
        }
        btns.addView(ui.ghost(if (store.trackingOn) "Pause" else "Resume") {
            store.trackingOn = !store.trackingOn
            if (store.trackingOn) Engine.resume(this) else Engine.pause(this)
            ensureService()
            show("home")
        }, hLp())
        hero.addView(btns)
        col.addView(hero)
        col.addView(space(14))

        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tile(label: String, value: String, last: Boolean) {
            val c = ui.card(18, 13)
            c.addView(ui.text(label, 12f, C.MUTED))
            c.addView(ui.text(value, 18f, C.TEXT, true).apply { setPadding(0, ui.dp(3), 0, 0) })
            tiles.addView(c, LinearLayout.LayoutParams(0, -2, 1f).apply { if (!last) rightMargin = ui.dp(10) })
        }
        tile("Today", dur(total(sessions, midnight(), now)), false)
        tile("This week", dur(total(sessions, midnight(6), now)), false)
        tile("Games", "${store.tracked.size} on", true)
        col.addView(tiles)
        col.addView(space(18))

        val rh = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(10)) }
        rh.addView(ui.text("Recent sessions", 16f, C.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        rh.addView(ui.text("See all", 13f, C.ACCENT, true).apply { setOnClickListener { show("stats") } })
        col.addView(rh)
        val recent = sessions.sortedByDescending { it.start }.take(4)
        if (recent.isEmpty()) {
            col.addView(ui.card(20, 14).apply { addView(ui.text("No sessions yet.", 14f, C.MUTED)) })
        } else {
            col.addView(group(recent.map { s ->
                val live = s.pkg == store.curPkg && s.start == store.curStart
                rowView(
                    letterTile(s.name.take(1).uppercase(Locale.getDefault())), s.name,
                    if (live) "Now" else whenText(s.start), ui.text(dur(s.end - s.start), 15f, C.TEXT, true), null
                )
            }))
        }
        return scroll(col)
    }

    // ---------- Games ----------

    private data class App(val pkg: String, val label: String)

    private val suggested = setOf(
        "com.mojang.minecraftpe", "org.levimc.launcher", "com.mobile.legends", "com.mihoyo.genshinimpact", "com.roblox.client",
        "com.dts.freefireth", "com.supercell.clashroyale", "com.supercell.clashofclans", "com.tencent.ig",
        "com.activision.callofduty.shooter", "com.miHoYo.hkrpg", "com.kiloo.subwaysurf"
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

    private fun gamesView(): View {
        val col = page()
        col.addView(heading("Games", "Switch on the apps that count as games."))
        col.addView(space(14))
        val search = input("Search installed apps")
        col.addView(search, ui.lp(h = ui.dp(48)))
        col.addView(space(10))

        val all = loadApps()
        val onCount = all.count { it.pkg in store.tracked }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All", "On ($onCount)", "Suggested").forEachIndexed { idx, label ->
            val on = idx == gamesFilter
            chips.addView(ui.text(label, 13f, if (on) C.DARK else C.TEXT, true).apply {
                background = if (on) ui.solid(C.ACCENT, 999) else ui.solid(0x24FFFFFF, 999)
                setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
                setOnClickListener { gamesFilter = idx; show("games") }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(8) })
        }
        col.addView(chips)
        col.addView(space(10))

        val base = when (gamesFilter) {
            1 -> all.filter { it.pkg in store.tracked }
            2 -> all.filter { it.pkg in suggested }
            else -> all
        }
        var shown: List<App> = base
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
                    background = ui.glass(18)
                    setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                    layoutParams = AbsListView.LayoutParams(-1, -2)
                }
                val icon = ImageView(this@MainActivity).apply {
                    try { setImageDrawable(packageManager.getApplicationIcon(app.pkg)) } catch (_: Exception) { }
                }
                row.addView(icon, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
                val names = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, ui.dp(8), 0) }
                names.addView(ui.text(app.label, 15f, C.TEXT, true).apply { setSingleLine(true) })
                names.addView(ui.text(app.pkg, 11f, C.MUTED).apply { setSingleLine(true) })
                row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(switchView(app.pkg in store.tracked, "Track ${app.label}") { on ->
                    val s = store.tracked.toMutableSet()
                    if (on) s.add(app.pkg) else s.remove(app.pkg)
                    store.tracked = s
                })
                return row
            }
        }
        lv.adapter = adapter
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase(Locale.getDefault()) ?: ""
                shown = if (q.isEmpty()) base else base.filter { it.label.lowercase(Locale.getDefault()).contains(q) || it.pkg.contains(q) }
                adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        col.addView(lv, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    // ---------- Stats ----------

    private fun statsView(): View {
        val col = page()
        col.addView(heading("Stats"))
        col.addView(space(14))

        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.glass(16)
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
                if (on) background = ui.solid(C.ACCENT, 12)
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

        val card = ui.card(26, 18)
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

        col.addView(ui.text("By game", 16f, C.TEXT, true).apply { setPadding(ui.dp(4), 0, 0, ui.dp(8)) })
        val per = LinkedHashMap<String, Long>()
        for (s in sessions) {
            val o = overlap(s, start, now)
            if (o > 0) per[s.name] = (per[s.name] ?: 0L) + o
        }
        val sorted = per.entries.sortedByDescending { it.value }
        if (sorted.isEmpty()) {
            col.addView(ui.card(20, 14).apply { addView(ui.text("Nothing recorded in this range.", 14f, C.MUTED)) })
        } else {
            val max = (sorted.first().value).toFloat()
            col.addView(group(sorted.map { e ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)) }
                val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                topRow.addView(ui.text(e.key, 15f, C.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
                topRow.addView(ui.text(dur(e.value), 15f, C.TEXT, true))
                row.addView(topRow)
                val track = FrameLayout(this).apply { background = ui.solid(0x22FFFFFF, 3) }
                val fill = View(this).apply { background = ui.solid(C.ACCENT, 3) }
                track.addView(fill, FrameLayout.LayoutParams(0, ui.dp(6)))
                track.post { fill.layoutParams = FrameLayout.LayoutParams((track.width * (e.value / max)).toInt().coerceAtLeast(ui.dp(6)), ui.dp(6)) }
                row.addView(track, ui.lp(h = ui.dp(6), top = 8))
                row
            }))
        }
        return scroll(col)
    }

    // ---------- Settings ----------

    private fun settingsView(): View {
        val col = page()
        col.addView(heading("Settings"))
        col.addView(space(14))

        val prof = ui.card(22, 14)
        prof.orientation = LinearLayout.HORIZONTAL
        prof.gravity = Gravity.CENTER_VERTICAL
        prof.setOnClickListener { show("appearance") }
        prof.addView(ui.avatar(54).apply { setImageBitmap(avatarBitmap()) })
        val pt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), 0, ui.dp(8), 0) }
        pt.addView(ui.text(store.displayName, 17f, C.TEXT, true))
        pt.addView(ui.text("Profile photo and wallpaper", 13f, C.MUTED))
        prof.addView(pt, LinearLayout.LayoutParams(0, -2, 1f))
        prof.addView(chevron())
        col.addView(prof)

        col.addView(sectionLabel("TRACKING"))
        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_track), "Track my games", "Records sessions in the background",
                switchView(store.trackingOn, "Track my games") { on ->
                    store.trackingOn = on
                    if (on) Engine.resume(this) else Engine.pause(this)
                    ensureService()
                }, null),
            rowView(iconTile(R.drawable.ic_nav_stats), "Minimum session", "Shorter sessions are ignored",
                valueChevron(secText(store.minSessionMs))) {
                choose("Minimum session", listOf(10_000L, 30_000L, 60_000L, 120_000L), { store.minSessionMs = it })
            },
            rowView(iconTile(R.drawable.ic_row_track), "Gap before a session ends", "Quick app switches do not split it",
                valueChevron(secText(store.graceMs))) {
                choose("Gap before a session ends", listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L), { store.graceMs = it })
            },
            rowView(iconTile(R.drawable.ic_row_info), "Show tracking notification", "Off hides it from the status bar",
                switchView(store.showNotif, "Show tracking notification") { on ->
                    store.showNotif = on
                    restartService()
                }, null)
        )))

        col.addView(sectionLabel("SETUP"))
        val todo = (if (hasUsageAccess()) 0 else 1) + (if (notifGranted()) 0 else 1) + (if (batteryOk()) 0 else 1)
        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_shield), "Permissions", "Usage Access, notifications, battery",
                chipRow(
                    if (todo == 0) ui.pill("All good", C.GREEN, 0x2A6EE7A0) else ui.pill("$todo to fix", C.AMBER, 0x2AF6B26B),
                    chevron()
                )) { show("permissions") },
            rowView(iconTile(R.drawable.ic_row_chat), "Discord presence", "Show your game on Discord",
                chipRow(
                    if (Presence.available) ui.pill("Ready", C.GREEN, 0x2A6EE7A0) else ui.pill("Soon", C.AMBER, 0x2AF6B26B),
                    chevron()
                )) { show("discord") }
        )))

        col.addView(sectionLabel("DATA"))
        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_data), "Export history", "Share your sessions as CSV text", chevron()) { exportCsv() },
            rowView(iconTile(R.drawable.ic_row_data), "Clear session history", "Cannot be undone",
                ui.text("Clear", 14f, 0xFFFF8A8A.toInt(), true)) {
                AlertDialog.Builder(this).setTitle("Clear session history?")
                    .setMessage("All recorded sessions will be deleted.")
                    .setPositiveButton("Clear") { _, _ -> store.clearHistory(); toast("History cleared") }
                    .setNegativeButton("Cancel", null).show()
            }
        )))
        col.addView(space(10))
        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_info), "About Discold", "Version ${versionName()} · open source", null) {
                showAbout()
            }
        )))
        return scroll(col)
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    private fun choose(titleText: String, options: List<Long>, set: (Long) -> Unit) {
        AlertDialog.Builder(this).setTitle(titleText)
            .setItems(options.map { secText(it) }.toTypedArray()) { _, i -> set(options[i]); show("settings") }
            .show()
    }

    private fun exportCsv() {
        val sb = StringBuilder("game,package,start,end,seconds\n")
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (s in store.sessions()) {
            sb.append('"').append(s.name.replace("\"", "\"\"")).append("\",").append(s.pkg).append(',')
                .append(f.format(Date(s.start))).append(',').append(f.format(Date(s.end))).append(',')
                .append((s.end - s.start) / 1000).append('\n')
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Discold sessions")
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(send, "Share sessions"))
    }

    // ---------- Profile and wallpaper ----------

    private fun appearanceView(): View {
        val col = page()
        col.addView(backHeader("Profile and wallpaper"))
        col.addView(space(16))

        val pc = ui.card(24, 16)
        val prow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        prow.addView(ui.avatar(84).apply {
            setImageBitmap(avatarBitmap())
            contentDescription = "Change profile photo"
            setOnClickListener { pick(REQ_AVATAR) }
        })
        val nameCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), 0, 0, 0) }
        nameCol.addView(ui.text("DISPLAY NAME", 12f, C.MUTED, true).apply { letterSpacing = 0.1f; setPadding(0, 0, 0, ui.dp(6)) })
        val name = input("Your name", store.displayName)
        name.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val n = s?.toString()?.trim() ?: ""
                if (n.isNotEmpty()) store.displayName = n
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        nameCol.addView(name, ui.lp(h = ui.dp(46)))
        prow.addView(nameCol, LinearLayout.LayoutParams(0, -2, 1f))
        pc.addView(prow)
        val pb = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, ui.dp(14), 0, 0) }
        pb.addView(ui.primary("Choose photo") { pick(REQ_AVATAR) }, hLp(weight = 1f, h = 46).apply { rightMargin = ui.dp(10) })
        pb.addView(ui.ghost("Remove") { File(filesDir, "avatar.jpg").delete(); show("appearance") }, hLp(weight = 1f, h = 46))
        pc.addView(pb)
        col.addView(pc)

        col.addView(sectionLabel("WALLPAPER"))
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
                    show("appearance")
                }
            }
            val frame = FrameLayout(this).apply {
                background = ui.glass(18, 0, if (selected) C.ACCENT else C.STROKE)
                setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
                addView(sw, FrameLayout.LayoutParams(-1, -1))
            }
            cell.addView(frame, LinearLayout.LayoutParams(-1, ui.dp(78)))
            cell.addView(ui.text(names[i], 12f, if (selected) C.ACCENT else C.MUTED, selected).apply { setPadding(0, ui.dp(6), 0, 0) })
            row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i < names.size - 1) rightMargin = ui.dp(8) })
        }
        col.addView(row)
        col.addView(space(14))

        val card = ui.card(24, 16)
        card.addView(ui.text("Your own photo", 15f, C.TEXT, true))
        card.addView(ui.text("Stays on your phone. Not uploaded anywhere.", 13f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, ui.dp(12)) })
        card.addView(ui.ghost("Choose from gallery") { pick(REQ_WALLPAPER) })
        if (custom) {
            card.addView(ui.text("Darkness, keeps text readable", 13f, C.MUTED).apply { setPadding(0, ui.dp(14), 0, ui.dp(4)) })
            card.addView(SeekBar(this).apply {
                max = 85
                progress = store.wpDim
                progressTintList = ColorStateList.valueOf(C.ACCENT)
                thumbTintList = ColorStateList.valueOf(C.ACCENT)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        store.wpDim = p
                        scrim.setBackgroundColor((p * 255 / 100) shl 24)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
            card.addView(ui.ghost("Remove my photo") {
                File(filesDir, "wallpaper.jpg").delete()
                applyWallpaper()
                show("appearance")
            }, ui.lp(top = 12))
        }
        col.addView(card)
        return scroll(col)
    }

    // ---------- Permissions ----------

    private fun permissionsView(): View {
        val col = page()
        col.addView(backHeader("Permissions"))
        col.addView(space(16))

        val usage = hasUsageAccess()
        val ago = (System.currentTimeMillis() - store.lastSync) / 1000
        val alive = store.trackingOn && usage && store.lastSync > 0 && ago < 30
        val tr = ui.card(22, 16)
        tr.orientation = LinearLayout.HORIZONTAL
        tr.gravity = Gravity.CENTER_VERTICAL
        tr.addView(View(this).apply { background = ui.solid(if (alive) C.GREEN else C.AMBER, 99) }, LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)))
        val tt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), 0, 0, 0) }
        tt.addView(ui.text(if (alive) "Tracker is running" else if (!store.trackingOn) "Tracking is paused" else "Tracker is idle", 16f, C.TEXT, true))
        tt.addView(ui.text(if (store.lastSync == 0L) "Has not run yet" else "Last check $ago s ago", 13f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, 0) })
        tr.addView(tt)
        col.addView(tr)
        col.addView(space(12))

        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_shield), "Usage Access", "Lets Discold see which game is open",
                if (usage) ui.pill("Granted", C.GREEN, 0x2A6EE7A0) else ui.pill("Open", C.AMBER, 0x2AF6B26B)) {
                if (!usage) startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            rowView(iconTile(R.drawable.ic_row_info), "Notifications", "Shows the tracking notification",
                if (notifGranted()) ui.pill("Granted", C.GREEN, 0x2A6EE7A0) else ui.pill("Allow", C.AMBER, 0x2AF6B26B)) {
                if (!notifGranted()) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
            }
        )))
        col.addView(space(12))

        val bat = ui.card(20, 14)
        val brow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val bt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bt.addView(ui.text("Battery", 15f, C.TEXT, true))
        bt.addView(ui.text("Stop the phone from closing Discold", 12f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, 0) })
        brow.addView(bt, LinearLayout.LayoutParams(0, -2, 1f))
        brow.addView(if (batteryOk()) ui.pill("Allowed", C.GREEN, 0x2A6EE7A0) else ui.pill("Restricted", C.AMBER, 0x2AF6B26B))
        bat.addView(brow)
        if (!batteryOk()) bat.addView(ui.ghost("Open battery settings") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }, ui.lp(top = 12))
        col.addView(bat)
        col.addView(ui.text(
            "Tip for realme: lock Discold in the recent apps list and allow background usage. If tracking is ever interrupted, Discold catches up when you open it.",
            13f, C.MUTED
        ).apply { setPadding(ui.dp(6), ui.dp(14), ui.dp(6), 0); setLineSpacing(0f, 1.2f) })
        return scroll(col)
    }

    // ---------- Discord ----------

    private fun discordView(): View {
        val col = page()
        col.addView(backHeader("Discord presence"))
        col.addView(space(16))

        val prev = ui.card(24, 16)
        prev.addView(ui.text("PREVIEW", 11f, C.MUTED, true).apply { letterSpacing = 0.1f; setPadding(0, 0, 0, ui.dp(12)) })
        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        pr.addView(iconTile(R.drawable.ic_nav_games, 68, 32, 16))
        val pt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), 0, 0, 0) }
        val live = store.curPkg != null
        pt.addView(ui.text("Playing", 12f, C.MUTED))
        pt.addView(ui.text(if (live) store.curName else "Your game", 17f, C.TEXT, true).apply { setSingleLine(true); ellipsize = TextUtils.TruncateAt.END })
        pt.addView(ui.text(if (live) clock(System.currentTimeMillis() - store.curStart) + " elapsed" else "00:00:00 elapsed", 13f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, 0) })
        pr.addView(pt, LinearLayout.LayoutParams(0, -2, 1f))
        prev.addView(pr)
        col.addView(prev)
        col.addView(space(12))

        val idc = ui.card(22, 16)
        idc.addView(ui.text("Your Discord application ID", 15f, C.TEXT, true))
        idc.addView(ui.text("From the Discord Developer Portal. Saved on this phone only.", 12f, C.MUTED).apply { setPadding(0, ui.dp(2), 0, ui.dp(10)) })
        val id = input("Application ID", store.appId)
        idc.addView(id, ui.lp(h = ui.dp(46)))
        idc.addView(ui.primary("Save") { store.appId = id.text.toString().trim(); toast("Saved") }, ui.lp(top = 10))
        col.addView(idc)
        col.addView(space(12))

        val discord = try { packageManager.getPackageInfo("com.discord", 0); true } catch (_: Exception) { false }
        col.addView(group(listOf(
            rowView(iconTile(R.drawable.ic_row_chat), "Show on Discord", "Send my current game to Discord",
                switchView(store.presenceOn, "Show on Discord") { store.presenceOn = it }, null),
            rowView(iconTile(R.drawable.ic_row_chat), "Discord app", "Installed and signed in on this phone",
                if (discord) ui.pill("Found", C.GREEN, 0x2A6EE7A0) else ui.pill("Not found", C.AMBER, 0x2AF6B26B), null),
            rowView(iconTile(R.drawable.ic_row_lock), "Discord SDK", if (Presence.available) "Included in this build" else "Not included in this build",
                if (Presence.available) ui.pill("Ready", C.GREEN, 0x2A6EE7A0) else ui.pill("Missing", C.AMBER, 0x2AF6B26B), null),
            rowView(iconTile(R.drawable.ic_row_chat), "Show game name", "Otherwise it says just \"a game\"",
                switchView(store.presenceName, "Show game name") { store.presenceName = it }, null),
            rowView(iconTile(R.drawable.ic_row_chat), "Show timer", "Counts up while you play",
                switchView(store.presenceTimer, "Show timer") { store.presenceTimer = it }, null)
        )))
        col.addView(space(12))

        val tc = ui.card(22, 16)
        tc.addView(ui.text("Test", 15f, C.TEXT, true))
        val result = ui.text("Last result: " + Presence.status(), 12f, C.MUTED).apply { setPadding(0, ui.dp(4), 0, ui.dp(10)) }
        tc.addView(result)
        tc.addView(ui.text("Game icon: " + Presence.iconStatus(store), 12f, C.MUTED).apply { setPadding(0, 0, 0, ui.dp(10)) })
        tc.addView(ui.primary("Send test status") {
            store.appId = id.text.toString().trim()
            toast(Presence.test(this, store))
            result.postDelayed({ result.text = "Last result: " + Presence.status() }, 1500)
        })
        col.addView(tc)
        return scroll(col)
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { toast("Cannot open the link") }
    }

    private fun showAbout() {
        val d = android.app.Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(22), ui.dp(26), ui.dp(22), ui.dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF2171A2B.toInt()); cornerRadius = ui.dp(28).toFloat(); setStroke(ui.dp(1), 0x33FFFFFF)
            }
        }
        box.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(ui.dp(76), ui.dp(76)))
        box.addView(ui.text("Discold", 22f, C.TEXT, true).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(12), 0, 0) })
        box.addView(ui.text("Version ${versionName()} · open source", 13f, C.MUTED).apply { gravity = Gravity.CENTER })
        box.addView(ui.text("Your Games, Your Presence.", 14f, C.TEXT).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(10), 0, ui.dp(16)) })

        fun linkRow(title: String, sub: String, url: String): View {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x1AFFFFFF); cornerRadius = ui.dp(18).toFloat(); setStroke(ui.dp(1), 0x22FFFFFF)
                }
                isClickable = true
                setOnClickListener { openUrl(url) }
            }
            r.addView(ui.text(title, 15f, C.TEXT, true))
            r.addView(ui.text(sub, 13f, C.ACCENT).apply { paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG; setPadding(0, ui.dp(2), 0, 0) })
            return r
        }
        box.addView(linkRow("Traktir me", "https://saweria.co/Anonimusy", "https://saweria.co/Anonimusy"), ui.lp())
        box.addView(space(10))
        box.addView(linkRow("Source code", "github.com/Im-Jakson/DiscoldPresence", "https://github.com/Im-Jakson/DiscoldPresence"), ui.lp())
        box.addView(ui.primary("OK") { d.dismiss() }, ui.lp(top = 16))
        d.setContentView(box)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    companion object {
        const val REQ_AVATAR = 1
        const val REQ_WALLPAPER = 2
    }
}
