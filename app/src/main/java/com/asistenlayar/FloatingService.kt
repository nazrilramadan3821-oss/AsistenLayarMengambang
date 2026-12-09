package com.asistenlayar

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Maskot CARLEY mengambang di layar. Ketuk maskot -> panel berisi daftar aplikasi
 * (yang bisa ditambah) dan tab Chat. Ketuk aplikasi -> dibuka mengambang.
 */
class FloatingService : Service() {

    companion object {
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        const val ACTION_STOP = "com.asistenlayar.STOP"
        private const val CHANNEL_ID = "asisten"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private class Win(
        val root: LinearLayout,
        val params: WindowManager.LayoutParams,
        val title: TextView
    ) {
        var shown = false
    }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private val imm by lazy { getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager }
    private val ui = Handler(Looper.getMainLooper())

    // Maskot
    private var mascotView: View? = null
    private var mascotWeb: WebView? = null
    private lateinit var mascotParams: WindowManager.LayoutParams
    private var mascotShown = false

    // Panel (tab Aplikasi + tab Chat)
    private var launcher: Win? = null
    private lateinit var launcherBody: FrameLayout
    private lateinit var appsScroll: ScrollView
    private lateinit var appsRoot: LinearLayout
    private lateinit var chatView: LinearLayout
    private lateinit var chatBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var input: EditText
    private lateinit var tabApps: TextView
    private lateinit var tabChat: TextView

    // Jendela web mengambang
    private val webWindows = mutableListOf<Pair<Win, WebView>>()

    private var busy = false
    private val history = mutableListOf<Pair<String, String>>()
    private val cmdRegex = Regex("\\[\\[BUKA:(.+?)\\]\\]")
    private val toIdle = Runnable { setMood("idle", "siap") }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> setMascotRunning(false)
                Intent.ACTION_SCREEN_ON -> setMascotRunning(true)
            }
        }
    }

    private val freeformOk by lazy {
        packageManager.hasSystemFeature("android.software.freeform_window_management")
    }

    // Daftar aplikasi yang punya ikon peluncur: (nama, package)
    private val apps: List<Pair<String, String>> by lazy {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packageManager.queryIntentActivities(i, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Asisten Layar AI", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CARLEY aktif")
            .setContentText("Ketuk untuk pengaturan")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Matikan",
                    stop
                ).build()
            )
            .build()
        startForeground(1, notif)

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        )
        buildMascotWindow()
    }

    override fun onDestroy() {
        ui.removeCallbacks(toIdle)
        runCatching { unregisterReceiver(screenReceiver) }
        webWindows.toList().forEach { closeWebWindow(it.first, it.second) }
        launcher?.let { hideWin(it) }
        mascotView?.let { v ->
            if (mascotShown) runCatching { wm.removeView(v) }
        }
        mascotShown = false
        mascotWeb?.destroy()
        mascotWeb = null
        mascotView = null
        super.onDestroy()
    }

    // ---------- Dasar jendela mengambang ----------

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
    }

    private fun headerBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 18f
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        setOnClickListener { onClick() }
    }

    private fun showWin(w: Win) {
        if (!w.shown) {
            wm.addView(w.root, w.params)
            w.shown = true
        }
    }

    private fun hideWin(w: Win) {
        if (w.shown) {
            runCatching { wm.removeView(w.root) }
            w.shown = false
        }
    }

    private fun setWinFocusable(w: Win, on: Boolean) {
        if (!w.shown) return
        val old = w.params.flags
        val new = if (on) {
            old and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            old or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (new == old) return
        w.params.flags = new
        wm.updateViewLayout(w.root, w.params)
    }

    /** Jendela dengan header biru (geser), tombol tutup, isi, dan pegangan ubah ukuran ◢. */
    private fun makeWindow(
        title: String,
        w: Int,
        h: Int,
        content: View,
        x: Int,
        y: Int,
        onClose: (Win) -> Unit,
        extra: List<Pair<String, () -> Unit>> = emptyList()
    ): Win {
        val params = overlayParams(w, h)
        params.x = x
        params.y = y

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#F01A2230"), 16)
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val win = Win(root, params, titleView)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(4), dp(4))
            val r = dp(16).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2F6FEB"))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        header.addView(titleView, lp(0, WRAP, 1f))
        extra.forEach { (label, action) -> header.addView(headerBtn(label, action)) }
        header.addView(headerBtn("✕") { onClose(win) })
        root.addView(header, lp(MATCH, WRAP))
        root.addView(content, lp(MATCH, 0, 1f))

        val handle = TextView(this).apply {
            text = "◢"
            textSize = 20f
            setTextColor(Color.parseColor("#9FB3C8"))
            setPadding(dp(20), dp(4), dp(12), dp(6))
        }
        root.addView(handle, lp(WRAP, WRAP).apply { gravity = Gravity.END })

        makeDraggable(header, root, params, onDown = { setWinFocusable(win, false) })
        makeResizable(handle, root, params)
        return win
    }

    private fun makeDraggable(
        handle: View,
        target: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null,
        onMoved: (() -> Unit)? = null,
        onDown: (() -> Unit)? = null
    ) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        handle.setOnTouchListener { _, e ->
            val dm = resources.displayMetrics
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    onDown?.invoke()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true
                    if (moved) {
                        params.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, dm.widthPixels - params.width))
                        params.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, dm.heightPixels - params.height))
                        wm.updateViewLayout(target, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) onMoved?.invoke() else onTap?.invoke()
                }
            }
            true
        }
    }

    private fun makeResizable(handle: View, target: View, params: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startW = 0
        var startH = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startW = params.width
                    startH = params.height
                }
                MotionEvent.ACTION_MOVE -> {
                    val dm = resources.displayMetrics
                    params.width = (startW + (e.rawX - downX)).toInt().coerceIn(dp(200), dm.widthPixels)
                    params.height = (startH + (e.rawY - downY)).toInt().coerceIn(dp(180), dm.heightPixels)
                    wm.updateViewLayout(target, params)
                }
            }
            true
        }
    }

    // ---------- Maskot ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildMascotWindow() {
        val dm = resources.displayMetrics
        mascotParams = overlayParams(dp(84), dp(105)).apply {
            x = prefs.getInt("mx", dm.widthPixels - dp(96))
            y = prefs.getInt("my", dm.heightPixels / 3)
        }

        val web = runCatching {
            WebView(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                settings.javaScriptEnabled = true
                webViewClient = WebViewClient()
                val html = assets.open("mascot.html").bufferedReader().use { it.readText() }
                loadDataWithBaseURL("https://carley.local/", html, "text/html", "utf-8", null)
            }
        }.getOrNull()

        val view: View = web ?: TextView(this).apply {
            text = "AI"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2F6FEB"))
            }
        }
        mascotWeb = web
        mascotView = view

        makeDraggable(
            view, view, mascotParams,
            onTap = { toggleLauncher() },
            onMoved = {
                prefs.edit().putInt("mx", mascotParams.x).putInt("my", mascotParams.y).apply()
            }
        )
        wm.addView(view, mascotParams)
        mascotShown = true
    }

    private fun setMascotRunning(on: Boolean) {
        val w = mascotWeb ?: return
        if (on) {
            w.onResume()
            w.resumeTimers()
        } else {
            w.onPause()
            w.pauseTimers()
        }
    }

    private fun setMood(mood: String, label: String) {
        ui.removeCallbacks(toIdle)
        launcher?.title?.text = "CARLEY · $label"
        mascotWeb?.evaluateJavascript("setState('$mood')", null)
    }

    // ---------- Panel ----------

    private fun toggleLauncher() {
        val l = launcher ?: buildLauncher()
        if (l.shown) {
            hideKeyboard()
            hideWin(l)
            return
        }
        val dm = resources.displayMetrics
        l.params.x = mascotParams.x.coerceIn(0, maxOf(0, dm.widthPixels - l.params.width))
        var y = mascotParams.y + mascotParams.height + dp(4)
        if (y + l.params.height > dm.heightPixels) {
            y = maxOf(0, mascotParams.y - l.params.height - dp(4))
        }
        l.params.y = y
        showWin(l)
        refreshApps()
    }

    private fun buildLauncher(): Win {
        val dm = resources.displayMetrics
        launcherBody = FrameLayout(this)
        appsRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }
        appsScroll = ScrollView(this).apply { addView(appsRoot) }
        buildChatView()

        tabApps = tabBtn("Aplikasi") { showTab(0) }
        tabChat = tabBtn("Chat") { showTab(1) }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(2))
            addView(tabApps)
            addView(tabChat)
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(tabs, lp(MATCH, WRAP))
        content.addView(launcherBody, lp(MATCH, 0, 1f))

        val win = makeWindow(
            "CARLEY · siap",
            minOf(dp(320), (dm.widthPixels * 0.92).toInt()),
            minOf(dp(420), (dm.heightPixels * 0.6).toInt()),
            content, 0, 0,
            onClose = { w ->
                hideKeyboard()
                hideWin(w)
            }
        )
        launcher = win
        showTab(0)
        return win
    }

    private fun tabBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick() }
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        tab.background = if (selected) rounded(Color.parseColor("#2F6FEB"), 12) else null
        tab.setTextColor(if (selected) Color.WHITE else Color.parseColor("#9FB3C8"))
    }

    private fun showTab(idx: Int) {
        hideKeyboard()
        launcherBody.removeAllViews()
        if (idx == 0) {
            launcherBody.addView(appsScroll, FrameLayout.LayoutParams(MATCH, MATCH))
            refreshApps()
        } else {
            launcherBody.addView(chatView, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        styleTab(tabApps, idx == 0)
        styleTab(tabChat, idx == 1)
    }

    private fun hideKeyboard() {
        if (::launcherBody.isInitialized) {
            imm.hideSoftInputFromWindow(launcherBody.windowToken, 0)
        }
        launcher?.let { setWinFocusable(it, false) }
    }

    private fun enableTyping(et: EditText) {
        et.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                launcher?.let { setWinFocusable(it, true) }
                ui.postDelayed({
                    et.requestFocus()
                    imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
                }, 100)
            }
            false
        }
    }

    // ---------- Tab Aplikasi ----------

    private fun loadEntries(): MutableList<String> {
        val arr = runCatching { JSONArray(prefs.getString("entries", "[]") ?: "[]") }
            .getOrDefault(JSONArray())
        return MutableList(arr.length()) { arr.getString(it) }
    }

    private fun saveEntries(l: List<String>) {
        val arr = JSONArray()
        l.forEach { arr.put(it) }
        prefs.edit().putString("entries", arr.toString()).apply()
    }

    private fun addEntry(entry: String): Boolean {
        val l = loadEntries()
        if (entry in l) return false
        l.add(entry)
        saveEntries(l)
        return true
    }

    private fun removeEntry(entry: String) {
        val l = loadEntries()
        l.remove(entry)
        saveEntries(l)
    }

    private fun cell(icon: View, label: String, onClick: () -> Unit, onLong: (() -> Unit)?): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener { onClick() }
            if (onLong != null) {
                setOnLongClickListener {
                    onLong()
                    true
                }
            }
        }
        c.addView(icon, lp(dp(44), dp(44)))
        c.addView(
            TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            lp(MATCH, WRAP).apply { topMargin = dp(4) }
        )
        return c
    }

    private fun entryCell(entry: String): View {
        if (entry.startsWith("app:")) {
            val pkg = entry.removePrefix("app:")
            val label = apps.firstOrNull { it.second == pkg }?.first ?: pkg
            val icon = ImageView(this).apply {
                setImageDrawable(runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull())
            }
            return cell(
                icon, label,
                onClick = {
                    launcher?.let { hideWin(it) }
                    toast(launchPackage(pkg, label))
                },
                onLong = {
                    removeEntry(entry)
                    toast("Dihapus: $label")
                    refreshApps()
                }
            )
        }
        val url = entry.removePrefix("web:")
        val label = Uri.parse(url).host?.removePrefix("www.") ?: url
        val icon = TextView(this).apply {
            text = "🌐"
            textSize = 24f
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor("#2A3445"), 12)
        }
        return cell(
            icon, label,
            onClick = {
                launcher?.let { hideWin(it) }
                openWebWindow(url, label)
            },
            onLong = {
                removeEntry(entry)
                toast("Dihapus: $label")
                refreshApps()
            }
        )
    }

    private fun addCell(): View {
        val icon = TextView(this).apply {
            text = "+"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor("#2F6FEB"), 12)
        }
        return cell(icon, "Tambah", onClick = { showPicker() }, onLong = null)
    }

    private fun refreshApps() {
        if (!::appsRoot.isInitialized) return
        appsRoot.removeAllViews()
        val entries = loadEntries()
        val cells = mutableListOf<View>()
        entries.forEach { cells.add(entryCell(it)) }
        cells.add(addCell())
        cells.chunked(3).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { row.addView(it, lp(0, WRAP, 1f)) }
            repeat(3 - chunk.size) { row.addView(View(this), lp(0, 1, 1f)) }
            appsRoot.addView(row, lp(MATCH, WRAP))
        }
        appsRoot.addView(
            TextView(this).apply {
                text = if (entries.isEmpty()) {
                    "Belum ada aplikasi. Ketuk + untuk menambah."
                } else {
                    "Ketuk untuk membuka, tahan untuk menghapus."
                }
                textSize = 11f
                setTextColor(Color.parseColor("#9FB3C8"))
                setPadding(dp(4), dp(10), dp(4), 0)
            },
            lp(MATCH, WRAP)
        )
    }

    private fun showPicker() {
        hideKeyboard()
        launcherBody.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }

        col.addView(TextView(this).apply {
            text = "‹ Kembali"
            textSize = 14f
            setTextColor(Color.parseColor("#6FA8FF"))
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnClickListener { showTab(0) }
        })

        col.addView(TextView(this).apply {
            text = "Tambah situs web (jendela mini yang pasti bisa mengambang):"
            textSize = 12f
            setTextColor(Color.parseColor("#9FB3C8"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        })
        val urlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val urlBox = EditText(this).apply {
            hint = "mis. m.youtube.com"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = rounded(Color.parseColor("#2A3445"), 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        enableTyping(urlBox)
        val addWeb = TextView(this).apply {
            text = "Tambah"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#2F6FEB"), 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { addWebEntry(urlBox.text.toString()) }
        }
        urlRow.addView(urlBox, lp(0, WRAP, 1f))
        urlRow.addView(addWeb, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        col.addView(urlRow, lp(MATCH, WRAP))

        col.addView(TextView(this).apply {
            text = "Atau pilih aplikasi terpasang:"
            textSize = 12f
            setTextColor(Color.parseColor("#9FB3C8"))
            setPadding(dp(4), dp(12), dp(4), dp(4))
        })
        val have = loadEntries()
        apps.forEach { (name, pkg) -> col.addView(pickRow(name, pkg, "app:$pkg" in have)) }

        launcherBody.addView(
            ScrollView(this).apply { addView(col) },
            FrameLayout.LayoutParams(MATCH, MATCH)
        )
    }

    private fun pickRow(name: String, pkg: String, added: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        val icon = ImageView(this).apply {
            setImageDrawable(runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull())
        }
        val label = TextView(this).apply {
            text = name
            textSize = 14f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val check = TextView(this).apply {
            text = if (added) "✓" else ""
            textSize = 16f
            setTextColor(Color.parseColor("#6FA8FF"))
        }
        row.addView(icon, lp(dp(32), dp(32)))
        row.addView(label, lp(0, WRAP, 1f).apply { leftMargin = dp(10) })
        row.addView(check, lp(WRAP, WRAP))
        row.setOnClickListener {
            if (addEntry("app:$pkg")) {
                check.text = "✓"
                toast("Ditambahkan: $name")
            } else {
                toast("$name sudah ada")
            }
        }
        return row
    }

    private fun addWebEntry(raw: String) {
        val u = raw.trim()
        if (u.isEmpty()) return
        val url = if (u.startsWith("http://") || u.startsWith("https://")) u else "https://$u"
        if (addEntry("web:$url")) toast("Situs ditambahkan") else toast("Situs sudah ada")
        showTab(0)
    }

    // ---------- Jendela web mengambang ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun openWebWindow(url: String, label: String) {
        val dm = resources.displayMetrics
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = WebViewClient()
        web.loadUrl(url)

        val back: () -> Unit = { if (web.canGoBack()) web.goBack() }
        val reload: () -> Unit = { web.reload() }
        val off = (webWindows.size % 5) * dp(24)
        val win = makeWindow(
            label,
            (dm.widthPixels * 0.92).toInt(),
            (dm.heightPixels * 0.5).toInt(),
            web,
            dp(12) + off,
            dp(90) + off,
            onClose = { w -> closeWebWindow(w, web) },
            extra = listOf("◀" to back, "⟳" to reload)
        )
        web.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) setWinFocusable(win, true)
            false
        }
        webWindows.add(win to web)
        showWin(win)
    }

    private fun closeWebWindow(win: Win, web: WebView) {
        hideWin(win)
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        webWindows.removeAll { it.first === win }
    }

    // ---------- Tab Chat & AI ----------

    private fun buildChatView() {
        chatView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        chatScroll = ScrollView(this).apply { addView(chatBox) }
        chatView.addView(chatScroll, lp(MATCH, 0, 1f))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        input = EditText(this).apply {
            hint = "Tulis perintah…"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 3
            background = rounded(Color.parseColor("#2A3445"), 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        enableTyping(input)
        val sendBtn = TextView(this).apply {
            text = "Kirim"
            textSize = 14f
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#2F6FEB"), 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { send() }
        }
        row.addView(input, lp(0, WRAP, 1f))
        row.addView(sendBtn, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        chatView.addView(row, lp(MATCH, WRAP))

        addMsg("Halo! Aku CARLEY. Coba ketik: \"buka YouTube\" atau tanya apa saja.", false)
    }

    private fun addMsg(text: String, mine: Boolean): TextView {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(Color.parseColor(if (mine) "#2F6FEB" else "#2A3445"), 12)
            maxWidth = (resources.displayMetrics.widthPixels * 0.7).toInt()
        }
        val l = lp(WRAP, WRAP).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            topMargin = dp(4)
        }
        chatBox.addView(tv, l)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        return tv
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return
        val key = prefs.getString("key", "").orEmpty()

        hideKeyboard()
        input.setText("")
        addMsg(text, true)

        if (key.isBlank()) {
            addMsg("API key belum diisi. Buka aplikasi Asisten Layar AI, isi API key, lalu tekan Simpan.", false)
            return
        }

        history.add("user" to text)
        while (history.size > 20) history.removeAt(0)
        while (history.isNotEmpty() && history[0].first != "user") history.removeAt(0)

        busy = true
        setMood("think", "berpikir…")
        val thinking = addMsg("…", false)
        val snapshot = history.toList()
        thread {
            val result = runCatching { callApi(snapshot) }
            ui.post { onReply(result, thinking) }
        }
    }

    private fun onReply(result: Result<String>, thinking: TextView) {
        busy = false
        result.onSuccess { reply ->
            history.add("assistant" to reply)
            val cmds = cmdRegex.findAll(reply).map { it.groupValues[1] }.toList()
            val clean = cmdRegex.replace(reply, "").trim()
            thinking.text = if (clean.isBlank()) "Oke." else clean
            cmds.forEach { addMsg(openApp(it), false) }
            setMood("talk", "menjawab…")
            ui.postDelayed(toIdle, 2500)
        }.onFailure { e ->
            if (history.isNotEmpty() && history.last().first == "user") {
                history.removeAt(history.size - 1)
            }
            thinking.text = "Gagal: ${e.message}"
            setMood("idle", "siap")
        }
    }

    private fun systemPrompt(): String {
        val list = apps.take(150).joinToString(", ") { it.first }
        return "Kamu adalah CARLEY, asisten AI berwujud maskot yang mengambang di layar HP Android pengguna. " +
            "Jawab singkat dan ramah dalam bahasa Indonesia, tanpa format markdown. " +
            "Jika pengguna meminta membuka aplikasi, tulis satu baris persis seperti ini: " +
            "[[BUKA:Nama Aplikasi]] dengan nama dari daftar aplikasi terpasang, lalu satu kalimat singkat. " +
            "Jangan menulis perintah itu kalau pengguna tidak meminta membuka aplikasi. " +
            "Daftar aplikasi terpasang: $list."
    }

    private fun callApi(msgs: List<Pair<String, String>>): String {
        val key = prefs.getString("key", "").orEmpty()
        val model = prefs.getString("model", DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }

        val arr = JSONArray()
        msgs.forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", systemPrompt())
            .put("messages", arr)

        val conn = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20000
            conn.readTimeout = 60000
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("x-api-key", key)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(text).getJSONObject("error").getString("message")
                }.getOrDefault("Permintaan ditolak")
                throw Exception("$msg (HTTP $code)")
            }

            val content = JSONObject(text).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val c = content.getJSONObject(i)
                if (c.optString("type") == "text") sb.append(c.optString("text"))
            }
            return sb.toString().trim()
        } finally {
            conn.disconnect()
        }
    }

    // ---------- Buka aplikasi ----------

    private fun findApp(name: String): Pair<String, String>? {
        val q = name.trim().lowercase()
        if (q.isEmpty()) return null
        return apps.firstOrNull { it.first.lowercase() == q }
            ?: apps.firstOrNull { it.first.lowercase().contains(q) }
            ?: apps.firstOrNull { q.contains(it.first.lowercase()) }
    }

    private fun openApp(name: String): String {
        val app = findApp(name) ?: return "Aplikasi \"$name\" tidak ditemukan."
        return launchPackage(app.second, app.first)
    }

    private fun launchPackage(pkg: String, label: String): String {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
            ?: return "Tidak bisa membuka $label."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        // Minta jendela mini (freeform). Hanya berhasil di HP/ROM yang mendukung.
        val dm = resources.displayMetrics
        val w = (dm.widthPixels * 0.75).toInt()
        val h = (dm.heightPixels * 0.5).toInt()
        val left = (dm.widthPixels - w) / 2
        val top = dm.heightPixels / 5
        val opts = ActivityOptions.makeBasic()
        opts.setLaunchBounds(Rect(left, top, left + w, top + h))
        runCatching {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(opts, 5) // 5 = WINDOWING_MODE_FREEFORM
        }

        val ok = if (freeformOk) {
            "Membuka $label…"
        } else {
            "Membuka $label (layar penuh: HP belum mendukung jendela mini untuk aplikasi)"
        }
        return try {
            startActivity(intent, opts.toBundle())
            ok
        } catch (e: Exception) {
            try {
                startActivity(intent)
                ok
            } catch (e2: Exception) {
                "Gagal membuka $label: ${e2.message}"
            }
        }
    }
}
