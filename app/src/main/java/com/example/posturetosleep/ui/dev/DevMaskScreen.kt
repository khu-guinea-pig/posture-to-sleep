package com.example.posturetosleep.ui.dev

import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.intervention.BlurCornerWindows
import com.example.posturetosleep.ui.intervention.CornerMaskView
import com.example.posturetosleep.ui.intervention.DevEffectMode
import com.example.posturetosleep.ui.intervention.DevPhoneEffectTest
import com.example.posturetosleep.ui.intervention.FrostTone
import com.example.posturetosleep.ui.intervention.GrayscaleRequest
import com.example.posturetosleep.ui.intervention.MaskSettings
import com.example.posturetosleep.ui.intervention.MaskSettingsStore
import com.example.posturetosleep.ui.intervention.MaskStyle
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.intervention.SystemOverlayWindow
import com.example.posturetosleep.ui.session.InAppGrayscalePreview
import com.example.posturetosleep.ui.session.SafeTicker
import java.util.Locale

/**
 * [개발자 모드 전용] 화면 가림 비교 시험(11-30). 세 가지 모서리 가림(검정·블러·불투명 유리)과 가림 없음을 골라
 * 크기·곡률·강도를 바꿔 보고, 앱 안 미리보기와 실제 다른 앱 위 시험([DevPhoneEffectTest])으로 비교한다.
 *
 * - 시험은 실제 개입 세션·AppCore 명령·이벤트 기록·서버와 무관하다. 설정은 [MaskSettingsStore]에 저장되고,
 *   11-30 결정으로 실제 개입도 이 설정(방식·값)을 쓴다. 저장값이 없으면 [MaskSettings.REAL_INTERVENTION].
 * - 블러는 앱 안 미리보기로 흉내 내지 않는다. 실제 cross-window blur를 다른 앱 위 시험으로만 보여 주고, 기기가 지원하지
 *   않으면 그 이유를 표시한다.
 */
class DevMaskScreen(private val context: Context, private val onBack: () -> Unit) {
    private val c = context
    private val store = MaskSettingsStore(c)
    private var settings: MaskSettings = store.load()
    private val ticker = SafeTicker(500L)

    // 미리보기
    private val previewContent = sampleContent()
    private val previewMask = CornerMaskView(c)
    private val previewGray = InAppGrayscalePreview(previewContent)
    private val previewNote = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT)
    private var previewMode = DevEffectMode.MASK
    private var previewAltStartMs = SystemClock.elapsedRealtime()

    // 설정
    private val styleGroup = RadioGroup(c).apply { orientation = RadioGroup.VERTICAL }
    private val toneGroup = RadioGroup(c).apply { orientation = RadioGroup.HORIZONTAL }
    private val sliders = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    // 실제 시험
    private var durationMs = 60_000L
    private val durationLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)
    private val phoneStatus = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)
    private val support = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)

    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.text(c, DevMenuModel.BANNER, DesignTokens.Type.CAPTION, Palette.WARNING, bold = true))
            addView(DesignKit.screenTitle(c, "화면 가림 비교 시험",
                "목표 자세 안에서 가림을 비교해요. 여기서 고른 방식과 값은 실제 개입에도 그대로 쓰여요."))

            addView(DesignKit.sectionTitle(c, "미리보기 (앱 안)"))
            addView(FrameLayout(c).apply {
                addView(previewContent, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                addView(previewMask, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                background = DesignKit.roundRect(c, Palette.SURFACE, DesignTokens.Radius.CARD)
                clipToOutline = true
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 300f)))
            addView(previewNote)
            addView(row("목표 안 (가림)" to { setPreview(DevEffectMode.MASK) },
                "목표 밖 (흑백)" to { setPreview(DevEffectMode.GRAYSCALE) },
                "번갈아" to { setPreview(DevEffectMode.ALTERNATE) }))

            addView(DesignKit.sectionTitle(c, "가림 방식"))
            addView(DesignKit.card(c).apply { addView(styleGroup) }, DesignKit.cardParams(c))
            addView(DesignKit.sectionTitle(c, "가림 조절"))
            addView(DesignKit.card(c).apply { addView(sliders) }, DesignKit.cardParams(c))
            addView(DesignKit.outlineButton(c, "기본 설정값 복원") {
                settings = store.reset()
                rebuildControls()
                applySettings()
            }, DesignKit.buttonParams(c, 8f))

            addView(DesignKit.sectionTitle(c, "실제 다른 앱 위에서 시험"))
            addView(DesignKit.card(c).apply {
                addView(DesignKit.text(c, "시작한 뒤 홈 버튼으로 나가 다른 앱에서 확인하세요. 정한 시간이 지나면 스스로 꺼져요. " +
                    "실제 개입 세션 중에는 시작할 수 없고, 시험 중 실제 세션이 시작되면 시험이 꺼져요.",
                    DesignTokens.Type.CAPTION, Palette.SUBTEXT))
                addView(durationLabel)
                addView(row("30초" to { setDuration(30_000L) }, "1분" to { setDuration(60_000L) }, "3분" to { setDuration(180_000L) }))
                addView(row("가림 시작" to { startPhone(DevEffectMode.MASK) },
                    "흑백 시작" to { startPhone(DevEffectMode.GRAYSCALE) },
                    "번갈아 시작" to { startPhone(DevEffectMode.ALTERNATE) }))
                addView(DesignKit.dangerButton(c, "시험 종료") { DevPhoneEffectTest.stop("종료 버튼") ; refresh() },
                    DesignKit.buttonParams(c, 6f))
                addView(phoneStatus)
            }, DesignKit.cardParams(c))

            addView(DesignKit.sectionTitle(c, "기기 지원"))
            addView(DesignKit.card(c).apply { addView(support) }, DesignKit.cardParams(c))
        }
        root = object : FrameLayout(c) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                DevPhoneEffectTest.onChange = { post { refresh() } }
                ticker.start({ isAttachedToWindow }) { tickPreview(); refresh() }
            }
            override fun onDetachedFromWindow() {
                ticker.stop()
                DevPhoneEffectTest.onChange = null
                previewGray.restore()
                super.onDetachedFromWindow()
            }
        }.apply {
            setBackgroundColor(Palette.BACKGROUND)
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(DesignKit.topBar(c, onBack = onBack))
                addView(DesignKit.scrollPage(c, page), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            })
        }
        rebuildControls()
        setDuration(durationMs)
        applySettings()
    }

    // ── 설정 ──────────────────────────────────────────────

    private fun rebuildControls() {
        styleGroup.setOnCheckedChangeListener(null)
        styleGroup.removeAllViews()
        MaskStyle.entries.forEach { style ->
            styleGroup.addView(RadioButton(c).apply {
                id = View.generateViewId()
                text = style.label
                tag = style
                isChecked = style == settings.style
            })
        }
        styleGroup.setOnCheckedChangeListener { g, id ->
            val style = g.findViewById<RadioButton>(id)?.tag as? MaskStyle ?: return@setOnCheckedChangeListener
            update(settings.copy(style = style))
            rebuildSliders()
        }
        rebuildSliders()
    }

    /** 선택한 방식에 해당하는 항목만 보여 준다. */
    private fun rebuildSliders() {
        sliders.removeAllViews()
        val s = settings
        if (s.style == MaskStyle.NONE) {
            sliders.addView(DesignKit.text(c, "가림 없음: 비교용으로 아무것도 가리지 않아요.", DesignTokens.Type.CAPTION, Palette.SUBTEXT))
            return
        }
        when (s.style) {
            MaskStyle.MOVING_STRIPE -> slider("세로줄 너비 (짧은 변 대비)", .01f, .5f, s.stripeWidthFraction, { pct(it) }) { update(settings.copy(stripeWidthFraction = it)) }
            MaskStyle.MOVING_CIRCLE -> slider("원 지름 (짧은 변 대비)", .05f, .8f, s.circleDiameterFraction, { pct(it) }) { update(settings.copy(circleDiameterFraction = it)) }
            MaskStyle.MOVING_RECTANGLE -> slider("직사각형 크기 (짧은 변 대비, 2:3)", .10f, .60f, s.rectangleWidthFraction, { pct(it) }) { update(settings.copy(rectangleWidthFraction = it)) }
            else -> slider("모서리 크기 (짧은 변 대비)", MaskSettings.MIN_SIZE, MaskSettings.MAX_SIZE, s.sizeFraction, { "${pct(it)}" }) { update(settings.copy(sizeFraction = it)) }
        }
        if (s.style == MaskStyle.MOVING_STRIPE || s.style == MaskStyle.MOVING_CIRCLE || s.style == MaskStyle.MOVING_RECTANGLE) {
            val isRect = s.style == MaskStyle.MOVING_RECTANGLE
            val frosted = when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripeFrosted; MaskStyle.MOVING_CIRCLE -> s.circleFrosted; else -> s.rectangleFrosted }
            toneGroup.setOnCheckedChangeListener(null)
            toneGroup.removeAllViews()
            listOf("검정" to null, "유리 · 흰색" to FrostTone.WHITE, "유리 · 회색" to FrostTone.GRAY).forEach { (label, tone) ->
                toneGroup.addView(RadioButton(c).apply {
                    id = View.generateViewId(); text = label; tag = tone ?: "BLACK"
                    isChecked = if (tone == null) !frosted else frosted && tone == settings.frostTone
                })
            }
            toneGroup.setOnCheckedChangeListener { group, id ->
                val selected = group.findViewById<RadioButton>(id)?.tag ?: return@setOnCheckedChangeListener
                val rect = settings.style == MaskStyle.MOVING_RECTANGLE
                val frost = selected != "BLACK"; val tone = selected as? FrostTone
                update(when (settings.style) {
                    MaskStyle.MOVING_STRIPE -> settings.copy(stripeFrosted = frost, frostTone = tone ?: settings.frostTone)
                    MaskStyle.MOVING_CIRCLE -> settings.copy(circleFrosted = frost, frostTone = tone ?: settings.frostTone)
                    else -> settings.copy(rectangleFrosted = frost, frostTone = tone ?: settings.frostTone)
                })
            }
            sliders.addView(DesignKit.text(c, "재질", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true))
            sliders.addView(toneGroup)
            val gradient = when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripeGradientFraction; MaskStyle.MOVING_CIRCLE -> s.circleGradientFraction; else -> s.rectangleGradientFraction }
            slider("그라데이션 범위", 0f, 1f, gradient, { pct(it) }) { update(when (settings.style) { MaskStyle.MOVING_STRIPE -> settings.copy(stripeGradientFraction = it); MaskStyle.MOVING_CIRCLE -> settings.copy(circleGradientFraction = it); else -> settings.copy(rectangleGradientFraction = it) }) }
            val alpha = when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripeAlpha; MaskStyle.MOVING_CIRCLE -> s.circleAlpha; else -> s.rectangleAlpha }
            slider("가림 불투명도", .1f, 1f, alpha, { pct(it) + capNote(it) }) { update(when (settings.style) { MaskStyle.MOVING_STRIPE -> settings.copy(stripeAlpha = it); MaskStyle.MOVING_CIRCLE -> settings.copy(circleAlpha = it); else -> settings.copy(rectangleAlpha = it) }) }
            val period = when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripePeriodSeconds; MaskStyle.MOVING_CIRCLE -> s.circlePeriodSeconds; else -> s.rectanglePeriodSeconds }
            slider("이동 주기 (초)", 2f, 30f, period.toFloat(), { "${it.toInt()}초" }) { update(when (settings.style) { MaskStyle.MOVING_STRIPE -> settings.copy(stripePeriodSeconds = it.toInt()); MaskStyle.MOVING_CIRCLE -> settings.copy(circlePeriodSeconds = it.toInt()); else -> settings.copy(rectanglePeriodSeconds = it.toInt()) }) }
        }
        slider("곡률 (1 직선 · 2 원호 · 4 모서리 쪽으로 좁음)", MaskSettings.MIN_SHAPE, MaskSettings.MAX_SHAPE, s.shapeExponent, { f1(it) }) {
            update(settings.copy(shapeExponent = it))
        }
        when (s.style) {
            MaskStyle.BLACK -> {
                slider("경계 부드러움", 0f, MaskSettings.MAX_SOFTNESS, s.softness, { f2(it) }) { update(settings.copy(softness = it)) }
                slider("검정 불투명도", 0f, 1f, s.blackAlpha, { pct(it) + capNote(it) }) { update(settings.copy(blackAlpha = it)) }
            }
            MaskStyle.FROSTED -> {
                slider("경계 부드러움", 0f, MaskSettings.MAX_SOFTNESS, s.softness, { f2(it) }) { update(settings.copy(softness = it)) }
                slider("유리 불투명도", 0f, 1f, s.frostedAlpha, { pct(it) + capNote(it) }) { update(settings.copy(frostedAlpha = it)) }
                toneGroup.setOnCheckedChangeListener(null)
                toneGroup.removeAllViews()
                FrostTone.entries.forEach { tone ->
                    toneGroup.addView(RadioButton(c).apply {
                        id = View.generateViewId()
                        text = tone.label
                        tag = tone
                        isChecked = tone == settings.frostTone
                    })
                }
                toneGroup.setOnCheckedChangeListener { g, id ->
                    (g.findViewById<RadioButton>(id)?.tag as? FrostTone)?.let { update(settings.copy(frostTone = it)) }
                }
                sliders.addView(DesignKit.text(c, "유리 색", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true))
                sliders.addView(toneGroup)
            }
            MaskStyle.BLUR -> {
                slider("블러 강도 (반경 px, 150 이하 권장)", 1f, MaskSettings.MAX_BLUR_RADIUS.toFloat(), s.blurRadiusPx.toFloat(),
                    { "${it.toInt()}px" }) { update(settings.copy(blurRadiusPx = it.toInt())) }
                slider("곡선 근사 단계 (모서리마다 창 수)", 1f, MaskSettings.MAX_BLUR_STEPS.toFloat(), s.blurSteps.toFloat(),
                    { "${it.toInt()}" }) { update(settings.copy(blurSteps = it.toInt())) }
                sliders.addView(DesignKit.text(c, "블러 영역은 사각형 창으로만 잘려 곡선을 계단 모양으로 근사해요.",
                    DesignTokens.Type.CAPTION, Palette.SUBTEXT))
            }
            MaskStyle.NONE -> Unit
            MaskStyle.MOVING_STRIPE, MaskStyle.MOVING_CIRCLE, MaskStyle.MOVING_RECTANGLE -> Unit
        }
    }

    private fun slider(label: String, min: Float, max: Float, value: Float, format: (Float) -> String, onChange: (Float) -> Unit) {
        val steps = 100
        val title = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true)
        fun valueAt(p: Int) = min + (max - min) * p / steps
        title.text = "$label: ${format(value)}"
        sliders.addView(title)
        sliders.addView(SeekBar(c).apply {
            this.max = steps
            progress = (((value - min) / (max - min)) * steps).toInt().coerceIn(0, steps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = valueAt(p)
                    title.text = "$label: ${format(v)}"
                    onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        })
    }

    /** 설정을 바꾸면 저장하고 미리보기·실제 시험에 바로 반영한다. */
    private fun update(next: MaskSettings) {
        settings = next.sanitized()
        store.save(settings)
        applySettings()
    }

    private fun applySettings() {
        DevPhoneEffectTest.update(settings)
        tickPreview()
        refresh()
    }

    // ── 미리보기 ──────────────────────────────────────────

    private fun setPreview(mode: DevEffectMode) {
        previewMode = mode
        previewAltStartMs = SystemClock.elapsedRealtime()
        tickPreview()
    }

    private fun tickPreview() {
        val gray = when (previewMode) {
            DevEffectMode.GRAYSCALE -> true
            DevEffectMode.MASK -> false
            DevEffectMode.ALTERNATE ->
                ((SystemClock.elapsedRealtime() - previewAltStartMs) / DevPhoneEffectTest.ALTERNATE_MS) % 2 == 0L
        }
        previewGray.apply(GrayscaleRequest(effectsOn = true, grayscale = gray))
        previewMask.settings = if (gray) null else settings
        previewNote.text = when {
            gray -> "목표 밖: 흑백(실제로는 3D 자세 안내도 함께 떠요)."
            settings.style == MaskStyle.BLUR -> "블러는 앱 안 미리보기를 만들지 않아요. 아래 \"실제 다른 앱 위에서 시험\"으로 확인하세요."
            settings.style == MaskStyle.MOVING_STRIPE -> "세로줄이 화면 좌우를 왕복해요. 실제 개입은 목표 자세 안에서 같은 설정을 사용해요."
            settings.style == MaskStyle.MOVING_CIRCLE -> "원형 가림이 설정 주기마다 위치를 옮기고 멈춰 있어요. 실제 개입에도 같은 설정을 사용해요."
            settings.style == MaskStyle.MOVING_RECTANGLE -> "2:3 직사각형 가림이 설정 주기마다 위치를 옮기고 멈춰 있어요. 실제 개입에도 같은 설정을 사용해요."
            settings.style == MaskStyle.NONE -> "목표 안: 가림 없음."
            else -> "목표 안: 컬러 + ${settings.style.label}. 앱 안 미리보기는 불투명도 상한 없이 그려요."
        }
    }

    // ── 실제 시험 ─────────────────────────────────────────

    private fun setDuration(ms: Long) {
        durationMs = ms
        durationLabel.text = "자동 종료: ${ms / 1000}초"
    }

    private fun startPhone(mode: DevEffectMode) {
        val session = runCatching { AppCoreProvider.get(c).state.value.session }.getOrNull()
        val real = session == SessionState.ACTIVE || session == SessionState.PAUSED
        val error = DevPhoneEffectTest.start(c, mode, settings, durationMs, realSessionRunning = real)
        phoneStatus.text = error ?: "시작함"
        refresh()
    }

    private fun refresh() {
        phoneStatus.text = buildString {
            if (DevPhoneEffectTest.active) {
                val left = DevPhoneEffectTest.endsAtMs?.let { ((it - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0) }
                append("시험 중: ${DevPhoneEffectTest.mode.label}")
                if (DevPhoneEffectTest.mode == DevEffectMode.ALTERNATE) append(if (DevPhoneEffectTest.showingGrayscale) " · 지금 흑백" else " · 지금 가림")
                append(" · 남은 시간 ${left ?: "-"}초")
            } else {
                append("꺼짐")
                DevPhoneEffectTest.lastStopReason?.let { append(" (마지막 종료: $it)") }
            }
        }
        val overlay = SystemOverlayWindow.get(c)
        val wm = c.getSystemService(WindowManager::class.java)
        support.text = buildString {
            appendLine("다른 앱 위 표시: ${if (overlay.isAvailable()) "허용됨" else "허용 필요"}")
            appendLine("휴대폰 흑백(WRITE_SECURE_SETTINGS): ${if (SystemGrayscaleOutput.shared(c).isAvailable()) "허용됨" else "허용 필요"}")
            appendLine("창 블러(cross-window blur): ${if (wm?.isCrossWindowBlurEnabled == true) "켜짐" else "꺼짐"} · 블러 가림: ${BlurCornerWindows.get(c).support().label}")
            append("다른 앱 위 가림 최대 불투명도(터치 통과 한도): ${pct(overlay.windowAlphaLimit())}")
        }
    }

    private fun capNote(alpha: Float): String {
        val cap = SystemOverlayWindow.get(c).windowAlphaLimit()
        return if (alpha > cap) " (다른 앱 위에서는 ${pct(cap)}로 제한)" else ""
    }

    // ── 부품 ──────────────────────────────────────────────

    private fun sampleContent(): View = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        val colors = listOf(0xFFE84048.toInt(), 0xFFF5B800.toInt(), 0xFF22A55B.toInt(), 0xFF2570F5.toInt(), 0xFF9B5DE5.toInt())
        for (color in colors) {
            addView(TextView(c).apply {
                setBackgroundColor(color)
                text = "가짜 앱 내용"
                setTextColor(Palette.ON_PRIMARY)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((label, action) in items) {
            addView(DesignKit.outlineButton(c, label) { action() }.apply {
                textSize = DesignTokens.Type.CAPTION
                minHeight = DesignTokens.dp(c, 40f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                val m = DesignTokens.dp(c, 3f)
                setMargins(m, m, m, m)
            })
        }
    }

    private fun pct(v: Float) = "${(v * 100).toInt()}%"
    private fun f1(v: Float) = String.format(Locale.US, "%.1f", v)
    private fun f2(v: Float) = String.format(Locale.US, "%.2f", v)
}
