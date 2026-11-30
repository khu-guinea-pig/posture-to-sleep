package com.example.posturetosleep.ui.design

import android.content.Context
import android.graphics.Color
import android.util.TypedValue

/**
 * 최종 앱 디자인 토큰. 레퍼런스(UI-Design/Design-Image.png, 12개 화면)에서 뽑은 값이다.
 * 기존 [com.example.posturetosleep.ui.home.ParticipantStyle]은 이번 단계에서 바꾸지 않는다(화면을 옮길 때 이 토큰으로 맞춘다).
 */
object DesignTokens {
    /** 색(ARGB). */
    object Palette {
        // 기본 바탕
        val BACKGROUND = Color.rgb(242, 244, 248)      // 연한 회청 바탕
        val SURFACE = Color.WHITE                       // 흰 카드
        val SURFACE_SELECTED = Color.rgb(237, 243, 255) // 선택된 카드(후보 A)
        val DIVIDER = Color.rgb(229, 232, 236)
        val TRACK = Color.rgb(226, 230, 236)            // 진행 막대 바탕

        // 글자
        val TEXT = Color.rgb(25, 31, 40)
        val SUBTEXT = Color.rgb(107, 118, 132)
        val FAINT = Color.rgb(176, 184, 193)

        // 주 색(버튼·선택)
        val PRIMARY = Color.rgb(37, 112, 245)
        val PRIMARY_PRESSED = Color.rgb(25, 88, 205)
        val PRIMARY_SOFT = Color.rgb(232, 240, 254)     // 안내 상자 바탕
        val ON_PRIMARY = Color.WHITE
        val DISABLED = Color.rgb(222, 226, 232)
        val ON_DISABLED = Color.rgb(150, 158, 170)

        // 밤(짙은 남색) — 홈 "오늘의 목표 취침" 카드, 개입 화면 배경
        val NIGHT = Color.rgb(30, 36, 54)
        val NIGHT_SURFACE = Color.rgb(48, 56, 79)
        val ON_NIGHT = Color.WHITE
        val ON_NIGHT_SUB = Color.rgb(176, 186, 210)
        /** 개입 진행 색(연보라 → 파랑). 1단계 채도 막대·30초 원, 2단계 가림 막대. */
        val ACCENT = Color.rgb(140, 150, 245)

        // 상태
        val SUCCESS = Color.rgb(34, 165, 91)
        val WARNING = Color.rgb(230, 140, 40)
        val DANGER = Color.rgb(232, 64, 72)
        val SCRIM = Color.argb(110, 0, 0, 0)            // 바텀시트 뒤 어둡게
    }

    /** 간격(dp). */
    object Space {
        const val PAGE = 20f        // 화면 좌우 여백
        const val CARD_GAP = 12f    // 카드 사이
        const val CARD_PADDING = 18f
        const val ROW_VERTICAL = 10f // 최종 보정: 14 -> 10(설명이 있는 줄이 레퍼런스보다 높았음)
        const val SECTION = 24f     // 덩어리 사이
        const val INLINE = 8f
    }

    /** 모서리(dp). */
    object Radius {
        const val CARD = 16f
        const val BUTTON = 14f
        const val SHEET = 24f
        const val BADGE = 10f
    }

    /** 글자 크기(sp). 글꼴은 시스템 기본. */
    object Type {
        const val DISPLAY = 40f   // 큰 숫자(23:30, 00:27:36)
        const val TITLE = 26f     // 화면 제목
        const val HEADLINE = 20f  // 카드 제목
        const val BODY = 16f
        const val LABEL = 15f
        const val CAPTION = 13f
    }

    /** 크기(dp). */
    object Size {
        const val BUTTON_HEIGHT = 54f
        const val TOP_BAR_HEIGHT = 52f
        const val TAB_BAR_HEIGHT = 64f
        const val TOUCH_MIN = 48f
    }

    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    fun dpF(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
}
