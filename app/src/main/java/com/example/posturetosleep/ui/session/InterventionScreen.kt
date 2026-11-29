package com.example.posturetosleep.ui.session

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LinearProgressView
import com.example.posturetosleep.ui.design.RingProgressView

/**
 * 개입 화면(5단계): 화면 10(1단계 자세 유도), 화면 11(2단계 화면 가림), 일시정지, 종료를 밤 화면 하나에서 바꿔 보여 준다.
 * 값은 [InterventionUiModel]이 정하고, 이 클래스는 그리기만 한다. 3D 안내([guideBox])에는 host가
 * [com.example.posturetosleep.ui.guide.PostureGuideView] 하나만 붙인다.
 * 버튼은 기존 명령만 보낸다: 일시정지 → Pause, 다시 시작 → Resume, 오늘 개입 취소 → CancelToday.
 */
class InterventionScreen(
    context: Context,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onCancelToday: () -> Unit,
    private val onAcknowledgeEnd: (String) -> Unit
) {
    private val c = context
    private val title = DesignKit.text(c, "", DesignTokens.Type.TITLE, Palette.ON_NIGHT, bold = true)
    private val subtitle = DesignKit.text(c, "", DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB).apply {
        setPadding(0, DesignTokens.dp(c, 6f), 0, DesignTokens.dp(c, 16f))
    }
    /** 3D 안내 자리. host가 PostureGuideView를 붙이고 뗀다. */
    val guideBox = FrameLayout(c).apply {
        background = DesignKit.roundRect(c, Palette.NIGHT_SURFACE, DesignTokens.Radius.CARD)
        clipToOutline = true
    }
    private val notice = DesignKit.infoNote(c, "", onNight = true)
    private val guidance = DesignKit.text(c, "", DesignTokens.Type.LABEL, Palette.ON_NIGHT, bold = true).apply {
        val p = DesignTokens.dp(c, 12f)
        setPadding(p, p, p, p)
        background = DesignKit.roundRect(c, Palette.NIGHT_SURFACE, DesignTokens.Radius.BADGE)
        visibility = View.GONE
    }

    // 1단계
    private val saturationLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB)
    private val saturationBar = bar()
    private val ring = RingProgressView(c).apply {
        trackColor = Palette.NIGHT_SURFACE
        fillColor = Palette.ACCENT
        valueColor = Palette.ON_NIGHT
        labelColor = Palette.ON_NIGHT_SUB
    }
    private val guidingSection = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(DesignKit.text(c, "화면 채도", DesignTokens.Type.LABEL, Palette.ON_NIGHT, bold = true))
        addView(saturationLabel)
        addView(saturationBar, barParams())
        addView(ring, LinearLayout.LayoutParams(DesignTokens.dp(c, 170f), DesignTokens.dp(c, 170f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = DesignTokens.dp(c, 20f)
        })
    }

    // 2단계
    private val obscureBar = bar()
    private val obscureLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB)
    private val remaining = DesignKit.text(c, "", DesignTokens.Type.DISPLAY, Palette.ON_NIGHT, bold = true).apply {
        gravity = Gravity.CENTER
    }
    private val obscuringSection = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(DesignKit.text(c, "화면 가림", DesignTokens.Type.LABEL, Palette.ON_NIGHT, bold = true))
        addView(obscureLabel)
        addView(obscureBar, barParams())
        addView(FrameLayout(c).apply {
            addView(DesignKit.text(c, "0%", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START))
            addView(DesignKit.text(c, "100%", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = DesignTokens.dp(c, 4f)
        })
        addView(DesignKit.card(c, DesignKit.CardStyle.NIGHT).apply {
            background = DesignKit.roundRect(c, Palette.NIGHT_SURFACE, DesignTokens.Radius.CARD)
            gravity = Gravity.CENTER_HORIZONTAL
            addView(DesignKit.text(c, "목표 시간까지", DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB).apply { gravity = Gravity.CENTER })
            addView(remaining)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = DesignTokens.dp(c, 20f)
        })
        addView(DesignKit.infoNote(c, "화면을 완전히 끄지 않고, 목표 시간에 맞춰 점진적으로 가려요.", onNight = true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = DesignTokens.dp(c, 16f)
            })
    }

    private val buttons = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private var buttonsKey: String? = null

    private val page = DesignKit.page(c).apply {
        setPadding(paddingLeft, DesignTokens.dp(c, 24f), paddingRight, paddingBottom)
        addView(title)
        addView(subtitle)
        addView(guidance, gap())
        addView(guideBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 280f)).apply {
            bottomMargin = DesignTokens.dp(c, 16f)
        })
        addView(notice, gap())
        addView(guidingSection)
        addView(obscuringSection)
        addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
        addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = DesignTokens.dp(c, DesignTokens.Space.SECTION)
        })
    }

    val root: View = DesignKit.scrollPage(c, page, Palette.NIGHT).apply {
        isClickable = true // 아래 화면이 눌리지 않게
    }

    fun setGuidance(message: String?) {
        guidance.text = message ?: ""
        guidance.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    fun render(v: InterventionView.Running) {
        title.text = v.title
        subtitle.text = v.subtitle
        guideBox.visibility = if (v.showGuide) View.VISIBLE else View.GONE
        notice.visibility = View.GONE
        val obscuring = !v.paused && v.stage == InterventionStage.OBSCURING
        guidingSection.visibility = if (!v.paused && !obscuring && !v.targetMissing) View.VISIBLE else View.GONE
        obscuringSection.visibility = if (obscuring) View.VISIBLE else View.GONE
        saturationLabel.text = "지금은 ${v.saturationPercent}%로 표시 중이에요."
        saturationBar.progress = v.saturationPercent / 100f
        ring.progress = v.ring.progress ?: 0f
        ring.value = v.ring.value
        ring.label = v.ring.label
        obscureLabel.text = "${v.obscurePercent}% 가림"
        obscureBar.progress = v.obscurePercent / 100f
        remaining.text = v.remaining ?: "연결 전"
        if (v.targetMissing && !v.paused) {
            notice.text = "ⓘ  ${UiText.TARGET_MISSING}"
            notice.visibility = View.VISIBLE
        }
        setButtons(if (v.paused) "paused" else if (obscuring) "obscuring" else "guiding") {
            if (v.paused) addView(DesignKit.primaryButton(c, "다시 시작") { onResume() }, DesignKit.buttonParams(c, 0f))
            else addView(DesignKit.nightButton(c, "일시정지") { onPause() }, DesignKit.buttonParams(c, 0f))
            addView(cancelButton(), DesignKit.buttonParams(c, 10f)) // 오늘 취소는 ACTIVE·PAUSED 어디서나(US-07)
        }
    }

    fun render(v: InterventionView.Ended) {
        title.text = v.title
        subtitle.text = v.body
        guideBox.visibility = View.GONE
        notice.visibility = View.GONE
        guidance.visibility = View.GONE
        guidingSection.visibility = View.GONE
        obscuringSection.visibility = View.GONE
        setButtons("ended:${v.key}") {
            addView(DesignKit.primaryButton(c, "확인") { onAcknowledgeEnd(v.key) }, DesignKit.buttonParams(c, 0f))
        }
    }

    private fun cancelButton() = DesignKit.dangerButton(c, "오늘 개입 취소") { onCancelToday() }

    /** 같은 버튼 묶음이면 다시 만들지 않는다(누르는 중에 버튼이 바뀌지 않게). */
    private fun setButtons(key: String, build: LinearLayout.() -> Unit) {
        if (key == buttonsKey) return
        buttonsKey = key
        buttons.removeAllViews()
        buttons.build()
    }

    private fun bar() = LinearProgressView(c).apply {
        trackColor = Palette.NIGHT_SURFACE
        fillColor = Palette.ACCENT
    }

    private fun barParams() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 10f)).apply {
        topMargin = DesignTokens.dp(c, 8f)
    }

    private fun gap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = DesignTokens.dp(c, 12f)
    }
}
