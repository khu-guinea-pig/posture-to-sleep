package com.example.posturetosleep.ui

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.example.posturetosleep.R

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = getString(R.string.setup_message)
            textSize = 20f
            setPadding(32, 48, 32, 48)
        })
    }
}
