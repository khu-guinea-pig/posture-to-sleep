package com.example.posturetosleep.ui

import android.app.Activity
import android.os.Bundle
import com.example.posturetosleep.R
import com.example.posturetosleep.ui.intervention.PostureTestScreen

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // B 시험 화면. 최종 화면 구조는 팀 통합 후 정한다.
        setContentView(PostureTestScreen(this, header = getString(R.string.setup_message)).root)
    }
}
