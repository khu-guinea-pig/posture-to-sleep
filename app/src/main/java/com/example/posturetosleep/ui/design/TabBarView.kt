package com.example.posturetosleep.ui.design

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.nav.AppTab

/**
 * 하단 탭 바(레퍼런스: 홈·기록·설정). 선택 상태만 그리며 화면 이동은 [onSelect]를 받은 쪽(AppNavigator)이 한다.
 * 아이콘은 다음 단계에서 벡터 아이콘을 붙일 수 있게 [setIcon]으로 열어 둔다(지금은 글자만).
 */
class TabBarView(context: Context, private val onSelect: (AppTab) -> Unit) : LinearLayout(context) {
    private val items = AppTab.entries.associateWith { tab -> item(tab) }
    var selected: AppTab? = null
        private set

    init {
        orientation = HORIZONTAL
        setBackgroundColor(Palette.SURFACE)
        minimumHeight = DesignTokens.dp(context, DesignTokens.Size.TAB_BAR_HEIGHT)
        // 위쪽 얇은 구분선 대신 살짝 띄운 그림자
        elevation = DesignTokens.dpF(context, 2f)
        for ((_, view) in items) addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }

    fun select(tab: AppTab?) {
        selected = tab
        for ((t, view) in items) {
            val on = t == tab
            view.setTextColor(if (on) Palette.PRIMARY else Palette.SUBTEXT)
            view.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            view.isSelected = on
        }
    }

    /** 탭 글자 위에 아이콘을 붙인다(벡터 drawable 등). */
    fun setIcon(tab: AppTab, icon: android.graphics.drawable.Drawable?) {
        val view = items.getValue(tab)
        icon?.setTint(view.currentTextColor)
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(null, icon, null, null)
    }

    private fun item(tab: AppTab) = TextView(context).apply {
        text = tab.label
        textSize = DesignTokens.Type.CAPTION
        gravity = Gravity.CENTER
        setTextColor(Palette.SUBTEXT)
        compoundDrawablePadding = DesignTokens.dp(context, 4f)
        isClickable = true
        isFocusable = true
        contentDescription = "${tab.label} 탭"
        setOnClickListener { onSelect(tab) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }
}
