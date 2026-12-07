package com.asistenlayar

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class FloatingService : Service() {

    companion object {
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        private const val CHANNEL_ID = "asisten"
    }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var panel: LinearLayout
    private lateinit var bubble: TextView
    private lateinit var chatBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var bubbleParams: WindowManager.LayoutParams

    private var panelShown = false
    private var bubbleShown = false
    private var busy = false

    private val history = mutableListOf<Pair<String, String>>()
    private val cmdRegex = Regex("\\[\\[BUKA:(.+?)\\]\\]")

    // Daftar aplikasi yang punya ikon peluncur: (nama, package)
    private val apps: List<Pair<String, String>> by lazy {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packageManager.queryIntentActivities(i, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Asisten Layar AI", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Asisten Layar AI aktif")
            .setContentText("Ketuk untuk membuka pengaturan")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pi)
            .build()
        startForeground(1, notif)

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        buildPanel()
        buildBubble()
        wm.addView(panel, panelParams)
        panelShown = true
    }

    override fun onDestroy() {
        runCatching { if (panelShown) wm.removeView(panel) }
        runCatching { if (bubbleShown) wm.removeView(bubble) }
        panelShown = false
        bubbleShown = false
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dp(16)
        y = dp(100)
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
    }

    private fun headerBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 18f
        setTextColor(Color.WHITE)
        setPadding(dp(12), dp(4), dp(12), dp(4))
        setOnClickListener { onClick() }
    }

    private fun buildPanel() {
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels

        panelParams = overlayParams(minOf(dp(320), (sw * 0.9).toInt()), minOf(dp(420), (sh * 0.6).toInt()))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#F01A2230"), 16)
        }

        // Header: seret untuk memindah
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
        val title = TextView(this).apply {
            text = "Asisten AI"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(headerBtn("—") { minimize() })
        header.addView(headerBtn("✕") { stopSelf() })
        panel.addView(
            header,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        makeDraggable(header, panel, panelParams)

        // Area chat
        chatBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        scroll = ScrollView(this).apply { addView(chatBox) }
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Baris input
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
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_DOWN) {
                    setFocusable(true)
                    ui.postDelayed({
                        input.requestFocus()
                        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                    }, 100)
                }
                false
            }
        }
        val sendBtn = TextView(this).apply {
            text = "Kirim"
            textSize = 14f
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#2F6FEB"), 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { send() }
        }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            sendBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { leftMargin = dp(6) }
        )
        panel.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // Pegangan ubah ukuran (pojok kanan bawah)
        val handle = TextView(this).apply {
            text = "◢"
            textSize = 20f
            setTextColor(Color.parseColor("#9FB3C8"))
            setPadding(dp(20), dp(4), dp(12), dp(6))
        }
        panel.addView(
            handle,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.END }
        )
        makeResizable(handle)

        addMsg(
            "Halo! Aku asisten layar. Coba ketik: \"buka YouTube\" atau tanya apa saja. " +
                "Tarik ◢ untuk mengubah ukuran, — untuk jadi bulatan.",
            false
        )
    }

    private fun buildBubble() {
        bubble = TextView(this).apply {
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
        bubbleParams = overlayParams(dp(52), dp(52))
        makeDraggable(bubble, bubble, bubbleParams) { restore() }
    }

    private fun makeDraggable(
        handle: View,
        target: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null
    ) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true
                    params.x = startX + dx.toInt()
                    params.y = maxOf(0, startY + dy.toInt())
                    wm.updateViewLayout(target, params)
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                }
            }
            true
        }
    }

    private fun makeResizable(handle: View) {
        var downX = 0f
        var downY = 0f
        var startW = 0
        var startH = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startW = panelParams.width
                    startH = panelParams.height
                }
                MotionEvent.ACTION_MOVE -> {
                    val dm = resources.displayMetrics
                    panelParams.width = (startW + (e.rawX - downX)).toInt().coerceIn(dp(200), dm.widthPixels)
                    panelParams.height = (startH + (e.rawY - downY)).toInt().coerceIn(dp(180), dm.heightPixels)
                    wm.updateViewLayout(panel, panelParams)
                }
            }
            true
        }
    }

    private fun setFocusable(on: Boolean) {
        if (!panelShown) return
        panelParams.flags = if (on) {
            panelParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            panelParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        wm.updateViewLayout(panel, panelParams)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(input.windowToken, 0)
        setFocusable(false)
    }

    private fun minimize() {
        if (!panelShown) return
        hideKeyboard()
        runCatching { wm.removeView(panel) }
        panelShown = false
        bubbleParams.x = panelParams.x
        bubbleParams.y = panelParams.y
        wm.addView(bubble, bubbleParams)
        bubbleShown = true
    }

    private fun restore() {
        if (!bubbleShown) return
        runCatching { wm.removeView(bubble) }
        bubbleShown = false
        panelParams.x = bubbleParams.x
        panelParams.y = bubbleParams.y
        wm.addView(panel, panelParams)
        panelShown = true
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
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            topMargin = dp(4)
        }
        chatBox.addView(tv, lp)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return tv
    }

    // ---------- Chat & AI ----------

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
        }.onFailure { e ->
            if (history.isNotEmpty() && history.last().first == "user") {
                history.removeAt(history.size - 1)
            }
            thinking.text = "Gagal: ${e.message}"
        }
    }

    private fun systemPrompt(): String {
        val list = apps.take(150).joinToString(", ") { it.first }
        return "Kamu adalah asisten AI yang mengambang di layar HP Android pengguna. " +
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
        val intent = packageManager.getLaunchIntentForPackage(app.second)
            ?: return "Tidak bisa membuka ${app.first}."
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

        return try {
            startActivity(intent, opts.toBundle())
            "Membuka ${app.first}…"
        } catch (e: Exception) {
            try {
                startActivity(intent)
                "Membuka ${app.first}…"
            } catch (e2: Exception) {
                "Gagal membuka ${app.first}: ${e2.message}"
            }
        }
    }
}
