package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 2. 연구 참여 동의(레퍼런스 2번). 실험 기간·개입 방식·수집 데이터는 바로 앞의 실험 안내([ExperimentGuideScreen])가
 * 설명하므로 여기서는 반복하지 않고, 동의와 참여자 권리(일시정지·당일 취소)만 보여 준다.
 * 동의해야 다음으로 간다([onAgree]). 안내는 뒤로 가기로 다시 볼 수 있다.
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
                addView(DesignKit.text(c, "연구 참여 동의", DesignTokens.Type.BODY, bold = true))
                addView(DesignKit.text(c,
                    "앞에서 본 실험 안내대로 측정·개입에 참여하고 데이터를 수집하는 데 동의하면 시작해 주세요.",
                    DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply { setPadding(0, DesignTokens.dp(c, 6f), 0, 0) })
            }, DesignKit.cardParams(c))

            addView(DesignKit.infoNote(c, "개입 중에는 언제든 일시정지하거나 그날 개입을 취소할 수 있어요. 실험 안내는 설정에서 다시 볼 수 있어요."))
            addView(View(c), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(DesignKit.primaryButton(c, "동의하고 시작하기") { onAgree() },
                DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, page)
    }
}
