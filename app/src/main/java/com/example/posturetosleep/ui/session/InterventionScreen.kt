package com.example.posturetosleep.ui.session

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.intervention.PostureZone

/**
 * 개입 화면: 목표 밖(흑백 + 3D 자세 안내), 목표 안(컬러 + 모서리 가림), 일시정지, 종료를 밤 화면 하나에서 바꿔 보여 준다.
 * 11-30: 단계(1단계 유도 → 2단계 점진적 가림)와 30초 유지 링을 없앴다.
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

    // 화면 효과 상태
    private val effectLabel = DesignKit.text(c, "", DesignTokens.Type.LABEL, Palette.ON_NIGHT, bold = true)
    private val effectNote = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB)
    private val remaining = DesignKit.text(c, "", DesignTokens.Type.DISPLAY, Palette.ON_NIGHT, bold = true).apply {
        gravity = Gravity.CENTER
    }
    private val effectSection = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(DesignKit.text(c, "화면 효과", DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB))
        addView(effectLabel)
        addView(effectNote)
        addView(DesignKit.card(c, DesignKit.CardStyle.NIGHT).apply {
            background = DesignKit.roundRect(c, Palette.NIGHT_SURFACE, DesignTokens.Radius.CARD)
            gravity = Gravity.CENTER_HORIZONTAL
            addView(DesignKit.text(c, "목표 시간까지", DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB).apply { gravity = Gravity.CENTER })
            addView(remaining)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = DesignTokens.dp(c, 20f)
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
        addView(effectSection)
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
        effectSection.visibility = if (!v.paused && !v.targetMissing) View.VISIBLE else View.GONE
        effectLabel.text = when (v.zone) {
            PostureZone.WITHIN -> "컬러 화면 · 화면 살짝 가림"
            PostureZone.OUTSIDE -> "흑백 화면 · 자세 안내"
            null -> "자세 확인 중"
        }
        effectNote.text = when (v.zone) {
            PostureZone.WITHIN -> "목표 자세를 벗어나면 다시 흑백으로 바뀌어요."
            PostureZone.OUTSIDE -> "지금은 채도 ${v.saturationPercent}%로 표시 중이에요."
            null -> "최근 몇 초 자세의 평균으로 판단해요."
        }
        remaining.text = v.remaining ?: "연결 전"
        if (v.targetMissing && !v.paused) {
            notice.text = "ⓘ  ${UiText.TARGET_MISSING}"
            notice.visibility = View.VISIBLE
        }
        setButtons(if (v.paused) "paused" else "running") {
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
        effectSection.visibility = View.GONE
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

    private fun gap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = DesignTokens.dp(c, 12f)
    }
}
