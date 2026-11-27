package com.example.posturetosleep.ui.home

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 참여자 화면 공통 스타일(Android View, 기본 글꼴).
 * 밝은 회색 배경, 흰색 둥근 카드, 굵고 큰 목표 시각, 파란색 주요 버튼, 넉넉한 여백.
 */
object ParticipantStyle {
    val BACKGROUND = Color.rgb(242, 244, 246)
    val CARD = Color.WHITE
    val TEXT = Color.rgb(25, 31, 40)
    val SUBTEXT = Color.rgb(107, 118, 132)
    val FAINT = Color.rgb(176, 184, 193)
    val PRIMARY = Color.rgb(49, 130, 246)
    val PRIMARY_PRESSED = Color.rgb(27, 100, 218)
    val DIVIDER = Color.rgb(229, 232, 235)

    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /** 흰색 둥근 카드 컨테이너. */
    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(CARD)
            cornerRadius = dp(context, 20f).toFloat()
        }
        val p = dp(context, 20f)
        setPadding(p, p, p, p)
    }

    fun cardParams(context: Context) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(context, 12f) }

    fun text(context: Context, value: String, sizeSp: Float = 16f, color: Int = TEXT, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    /** 파란색 주요 버튼(최소 높이 52dp). */
    fun primaryButton(context: Context, label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(context, 52f)
            val shape = GradientDrawable().apply { setColor(PRIMARY); cornerRadius = dp(context, 14f).toFloat() }
            background = RippleDrawable(ColorStateList.valueOf(PRIMARY_PRESSED), shape, null)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** 파란 글자 링크(누르기 쉽게 최소 높이 48dp). */
    fun link(context: Context, label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(PRIMARY)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(context, 48f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** 카드 안의 "제목 · 값" 한 줄. 값이 없으면 [emptyText]를 흐리게 보여 준다. */
    fun labeledRow(context: Context, label: String, value: String?, emptyText: String): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 44f)
            addView(text(context, label, 15f, SUBTEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(context, value ?: emptyText, 15f, if (value != null) TEXT else FAINT, bold = value != null).apply {
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f))
        }

    /** 화면 좌우·상하 여백을 준 세로 컨테이너. */
    fun page(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = dp(context, 20f)
        setPadding(side, dp(context, 24f), side, dp(context, 24f))
    }
}
