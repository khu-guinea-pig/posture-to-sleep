package com.example.posturetosleep.ui.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import java.time.LocalTime
import java.util.Locale

/**
 * 시·분을 위아래로 굴려서 고르는 입력 칸(다이얼로그 없음).
 * 값이 없을 때는 "선택해 주세요"로 보이고, 누르면 아래에 시(0~23)·분(0~59) 휠이 펼쳐진다.
 * [적용]을 눌러야 값이 정해진다(필수 입력에 기본값을 넣지 않기 위해).
 */
class TimeWheelField(
    context: Context,
    label: String,
    private val emptyText: String,
    /** 휠을 처음 펼칠 때 보여 줄 값(값이 없을 때). 저장되지는 않는다. */
    private val suggestion: () -> LocalTime?,
    /** null이면 "지우기" 버튼을 만들지 않는다. */
    private val onClear: (() -> Unit)?,
    /** 값 표시 형식. 취침 시각은 자정 이후면 "(다음 날)"을 붙인다. */
    private val display: (LocalTime) -> String = BedtimeSettings::format,
    private val onPicked: (LocalTime) -> Unit
) {
    private var value: LocalTime? = null
    private val valueButton = Button(context).apply { isAllCaps = false; setOnClickListener { toggle() } }
    private val hour = NumberPicker(context).apply {
        minValue = 0; maxValue = 23; wrapSelectorWheel = true
        setFormatter { String.format(Locale.US, "%02d", it) }
        descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS // 키보드 입력 없이 굴려서만 고름
    }
    private val minute = NumberPicker(context).apply {
        minValue = 0; maxValue = 59; wrapSelectorWheel = true
        setFormatter { String.format(Locale.US, "%02d", it) }
        descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
    }
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        addView(hour, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = ":"; textSize = 22f; setPadding(12, 0, 12, 0) })
        addView(minute, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(Button(context).apply {
            text = "적용"; isAllCaps = false
            setOnClickListener {
                val picked = LocalTime.of(hour.value, minute.value)
                collapse()
                onPicked(picked)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; textSize = 15f },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(valueButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
            onClear?.let { clear ->
                addView(Button(context).apply {
                    text = "지우기"; isAllCaps = false
                    setOnClickListener { collapse(); clear() }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        })
        addView(panel)
    }

    /** 표시 값을 바꾼다(저장 값이 바뀌었을 때 화면에서 부른다). */
    fun show(time: LocalTime?) {
        value = time
        valueButton.text = time?.let(display) ?: emptyText
    }

    private fun toggle() {
        if (panel.visibility == View.VISIBLE) {
            collapse()
            return
        }
        val start = value ?: suggestion() ?: LocalTime.of(23, 0)
        hour.value = start.hour
        minute.value = start.minute
        panel.visibility = View.VISIBLE
    }

    private fun collapse() {
        panel.visibility = View.GONE
    }
}
