package com.example.voicebubbleime

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 100, 60, 60)
        }

        val btnMic = Button(this).apply {
            text = "1. تفعيل صلاحية الميكروفون"
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@MainActivity,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    1
                )
            }
        }

        val btnOverlay = Button(this).apply {
            text = "2. تفعيل الظهور العائم فوق التطبيقات"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                }
            }
        }

        val btnEnableIme = Button(this).apply {
            text = "3. تفعيل Voice Bubble من إعدادات الكيبورد"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        val btnSelectIme = Button(this).apply {
            text = "4. اختيار Voice Bubble ككيبورد حالي"
            setOnClickListener {
                val imeManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imeManager.showInputMethodPicker()
            }
        }

        layout.addView(btnMic)
        layout.addView(btnOverlay)
        layout.addView(btnEnableIme)
        layout.addView(btnSelectIme)

        setContentView(layout)
    }
}
