package com.asistenlayar

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }

        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(24), px(20), px(24))
        }

        fun label(t: String, size: Float = 14f) = TextView(this).apply {
            text = t
            textSize = size
            setPadding(0, px(12), 0, px(4))
        }

        fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            isAllCaps = false
            setOnClickListener { onClick() }
        }

        col.addView(label("Asisten Layar AI  (versi 5)", 24f))
        col.addView(
            label(
                "Maskot CARLEY mengambang di layar. Ketuk maskotnya untuk membuka panel: " +
                    "daftar aplikasi pilihanmu dan tab Chat dengan AI. Matikan lewat tombol " +
                    "\"Matikan\" di notifikasi atau tombol Hentikan di bawah."
            )
        )

        col.addView(label("API key Anthropic"))
        val keyBox = EditText(this).apply {
            hint = "sk-ant-..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("key", ""))
        }
        col.addView(keyBox)

        col.addView(label("Model"))
        val modelBox = EditText(this).apply {
            setText(prefs.getString("model", FloatingService.DEFAULT_MODEL))
        }
        col.addView(modelBox)

        col.addView(label("Langkah:"))

        col.addView(btn("1. Izinkan tampil di atas aplikasi lain") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })

        col.addView(btn("2. Simpan & mulai asisten") {
            prefs.edit()
                .putString("key", keyBox.text.toString().trim())
                .putString("model", modelBox.text.toString().trim())
                .apply()
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Lakukan langkah 1 dulu", Toast.LENGTH_LONG).show()
            } else {
                startForegroundService(Intent(this, FloatingService::class.java))
                moveTaskToBack(true)
            }
        })

        col.addView(btn("Hentikan asisten") {
            stopService(Intent(this, FloatingService::class.java))
        })

        col.addView(label("Opsional, supaya aplikasi yang dibuka bisa berjendela mini:"))
        col.addView(btn("Buka Opsi pengembang") {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Aktifkan Opsi pengembang dulu: Pengaturan > Tentang ponsel > ketuk Versi perangkat lunak 7x",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        col.addView(
            label(
                "Di sana nyalakan \"Aktifkan jendela freeform\" dan \"Paksa aktivitas agar " +
                    "dapat diubah ukurannya\" kalau ada. Di sebagian HP (termasuk banyak vivo) " +
                    "opsi ini tidak ada, jadi aplikasi yang dibuka tetap layar penuh. " +
                    "Maskot dan jendela situs web tetap mengambang. Status HP kamu: " +
                    (if (packageManager.hasSystemFeature("android.software.freeform_window_management")) {
                        "mendukung jendela mini aplikasi."
                    } else {
                        "belum mendukung jendela mini aplikasi (tambahkan sebagai situs web di panel agar tetap mengambang)."
                    })
            )
        )

        setContentView(ScrollView(this).apply { addView(col) })
    }
}
