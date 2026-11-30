package com.poolaim.fourcorner

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.view.Gravity

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
        }
        box.addView(TextView(this).apply {
            text = "Pool Aim – 4 Corner Drawing Tool\n\nEnable overlay permission, then start the floating tool.\nOpen your pool game and mark the four table corners."
            textSize = 18f
        })
        box.addView(Button(this).apply {
            text = "1. Allow display over other apps"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
        })
        box.addView(Button(this).apply {
            text = "2. Start drawing overlay"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startService(Intent(this@MainActivity, DrawingOverlayService::class.java))
                    finish()
                } else {
                    android.widget.Toast.makeText(this@MainActivity, "Please allow overlay permission first", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        })
        setContentView(box)
    }
}
