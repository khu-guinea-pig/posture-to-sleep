package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 2. 연구 참여 안내·동의(레퍼런스 2번).
 * 내용은 문서 기준(requirements 참여자 흐름 1, 개인정보 경계, data-contract 1·3.2절):
 * 7일 측정(개입 없음) → 1주 개입, 수집하는 데이터, 집 위치는 기기에만, 언제든 일시정지·당일 취소.
 * 동의해야 다음으로 간다([onAgree]).
 */
class ConsentScreen(context: Context, private val onAgree: () -> Unit) {
    val root: View

    init {
        val c = context
        val page = DesignKit.page(c).apply {
            setPadding(paddingLeft, DesignTokens.dp(c, 40f), paddingRight, paddingBottom)
            addView(DesignKit.text(c, "반가워요!", DesignTokens.Type.BODY, Palette.PRIMARY, bold = true).apply {
                setPadding(0, 0, 0, DesignTokens.dp(c, 6f))
            })
            addView(DesignKit.screenTitle(c, SplashScreen.APP_NAME, "편안한 밤을 위한 수면 루틴"))

            addView(DesignKit.card(c).apply {
                addView(featureRow(c, "7일간 측정",
                    "평소 잠자리에서 스마트폰을 쓰는 자세와 주변 밝기를 기록해요. 이 기간에는 화면 개입이 없어요."))
                addView(DesignKit.divider(c))
                addView(featureRow(c, "개입",
                    "고른 자세에서 벗어나면 화면을 흑백으로 바꾸고 자세를 안내해요. 고른 자세일 때는 화면 모서리만 살짝 가려요. 스마트폰 사용을 강제로 막지 않아요."))
            }, DesignKit.cardParams(c))

            addView(DesignKit.card(c).apply {
                addView(DesignKit.text(c, "수집하는 데이터", DesignTokens.Type.BODY, bold = true))
                for (line in DATA_LINES) {
                    addView(DesignKit.text(c, "·  $line", DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
                        setPadding(0, DesignTokens.dp(c, 6f), 0, 0)
                    })
                }
            }, DesignKit.cardParams(c))

            addView(DesignKit.infoNote(c, "연구 참여를 위해 동의가 필요해요. 개입 중에는 언제든 일시정지하거나 그날 개입을 취소할 수 있어요."))
            addView(DesignKit.primaryButton(c, "시작하기") { onAgree() },
                DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, page)
    }

    private fun featureRow(c: Context, title: String, body: String) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        val v = DesignTokens.dp(c, 12f)
        setPadding(0, v, 0, v)
        addView(LineIconView(c, LineIconView.Icon.CALENDAR), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = DesignTokens.dp(c, 14f) })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(DesignKit.text(c, title, DesignTokens.Type.BODY, bold = true))
            addView(DesignKit.text(c, body, DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
                setPadding(0, DesignTokens.dp(c, 4f), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private companion object {
        /** 문서(requirements 범위·US-04, data-contract 1·3.2·8절) 요약. */
        val DATA_LINES = listOf(
            "기기 방향(중력 센서)과 주변 밝기를 1초마다 기록해요.",
            "화면 켜짐·꺼짐과 개입 시작·일시정지·취소 같은 기록을 남겨요.",
            "참여자 ID와 목표 취침·기상 시각을 연구 서버에 등록해요.",
            "집 위치와 실제 GPS 위치는 기기에만 두고 서버로 보내지 않아요."
        )
    }
}
