package com.example.posturetosleep.ui.main

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable

/**
 * 기록(레퍼런스 12번). 주간/전체 전환만 있고, 실제 기록 데이터가 연결되지 않아 두 쪽 모두 빈 상태를 보여 준다.
 * 준수율·정시 취침 횟수·평균 편차 같은 통계는 표시하지 않는다(문서 범위: 앱 안 실험 효과 분석 제외, 11-29 결정).
 * 개발자 모드 링크는 두지 않는다(설정 탭 맨 아래에만, 11-29 결정).
 */
class RecordsScreen(context: Context, private val onOpenSettings: () -> Unit) {
    enum class Period(val label: String, val emptyTitle: String) {
        WEEK("주간", "이번 주 기록이 아직 없어요"),
        ALL("전체", "전체 기록이 아직 없어요")
    }

    private val c = context
    private var period = Period.WEEK
    private val content = DesignKit.page(c)
    val root: View = DesignKit.scrollPage(c, content)

    fun render() {
        content.removeAllViews()
        content.addView(DesignKit.screenTitle(c, "기록").apply {
            setPadding(0, DesignTokens.dp(c, 20f), 0, DesignTokens.dp(c, 16f))
        })
        content.addView(segmented(), DesignKit.cardParams(c))
        content.addView(DesignKit.card(c).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            val v = DesignTokens.dp(c, 28f)
            setPadding(paddingLeft, v, paddingRight, v)
            addView(LineIconDrawable.view(c, LineIconDrawable.Icon.RECORDS, Palette.FAINT, 36f))
            addView(DesignKit.text(c, period.emptyTitle, DesignTokens.Type.BODY, Palette.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, DesignTokens.dp(c, 12f), 0, DesignTokens.dp(c, 4f))
            })
            addView(DesignKit.text(c, "기록이 연결되면 여기에 보여 드려요.", DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
                gravity = Gravity.CENTER
            })
        }, DesignKit.cardParams(c))
        content.addView(DesignKit.card(c).apply {
            addView(DesignKit.listRow(c, "설정", leading = LineIconDrawable.view(c, LineIconDrawable.Icon.SETTINGS, Palette.TEXT)) {
                onOpenSettings()
            })
        }, DesignKit.cardParams(c))
    }

    /** 주간/전체 전환(선택된 쪽은 파란 바탕). */
    private fun segmented() = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        val p = DesignTokens.dp(c, 4f)
        setPadding(p, p, p, p)
        background = DesignKit.roundRect(c, Palette.SURFACE, DesignTokens.Radius.BUTTON)
        for (option in Period.entries) {
            addView(segment(option), LinearLayout.LayoutParams(0, DesignTokens.dp(c, 44f), 1f))
        }
    }

    private fun segment(option: Period) = TextView(c).apply {
        val selected = option == period
        text = option.label
        gravity = Gravity.CENTER
        textSize = DesignTokens.Type.LABEL
        typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextColor(if (selected) Palette.ON_PRIMARY else Palette.SUBTEXT)
        if (selected) background = DesignKit.roundRect(c, Palette.PRIMARY, DesignTokens.Radius.BUTTON - 4f)
        isSelected = selected
        isClickable = true
        contentDescription = "${option.label} 기록"
        setOnClickListener { if (period != option) { period = option; render() } }
    }
}
