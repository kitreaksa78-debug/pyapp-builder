package com.poolaim.drawing

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
        }
        root.addView(TextView(this).apply {
            text = "Pool Aim Drawing Tool"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "គូសបន្ទាត់ និងវាស់ចម្ងាយលើអេក្រង់ហ្គេម។\n\nDRAW ON នឹងចាប់ touch ដូច្នេះហ្គេមមិនអាចទទួលការប៉ះក្នុងពេលគូសបាន។ បិទ DRAW ដើម្បីលេងធម្មតា។"
            textSize = 16f
            setPadding(0, 18, 0, 18)
        })
        root.addView(Button(this).apply {
            text = "អនុញ្ញាត Overlay"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ))
                } else {
                    Toast.makeText(this@MainActivity, "Overlay permission រួចរាល់", Toast.LENGTH_SHORT).show()
                }
            }
        })
        root.addView(Button(this).apply {
            text = "ចាប់ផ្ដើម Drawing Overlay"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startService(Intent(this@MainActivity, DrawingOverlayService::class.java))
                    moveTaskToBack(true)
                } else {
                    Toast.makeText(this@MainActivity, "សូមអនុញ្ញាត Overlay ជាមុន", Toast.LENGTH_LONG).show()
                }
            }
        })
        root.addView(Button(this).apply {
            text = "បិទ Overlay"
            setOnClickListener {
                stopService(Intent(this@MainActivity, DrawingOverlayService::class.java))
            }
        })
        setContentView(root)
    }
}
