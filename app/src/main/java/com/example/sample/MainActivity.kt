package com.example.sample

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
val broken = MissingType()

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = TextView(this)
        tv.text = "Hello from PyApp Builder"
        setContentView(tv)
    }
}
