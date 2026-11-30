package com.example.posturetosleep.ui.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 목표 취침·기상 시각 입력 화면(B, 레퍼런스 4번 "수면 일정").
 * - [onboarding] = true: 최초 실행. 두 시각을 모두 넣어야 완료할 수 있다(기본값 없음, US-01).
 * - [onboarding] = false: 설정 화면. 저장한 값을 불러와 수정한다.
 * 요일별 목표 취침 시각은 받지 않는다. A의 트리거·수집 구간이 공통 시각만 쓰므로 화면도 공통 시각만 쓴다(11-30 결정).
 *
 * 2단계(11-29): 모양만 새 디자인으로 바꿨다. 모델·검증·저장([BedtimeSettings], [store])과 입력 동작은 그대로다.
 */
class BedtimeSettingsScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val onboarding: Boolean,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(SleepWindows.ZONE) },
    /** 설정 화면에서 저장하지 않고 나갈 때(뒤로). */
    private val onCancel: () -> Unit = {},
    /** 온보딩 진행 표시(예: 3 / 5). 없으면 숨김. */
    private val step: Pair<Int, Int>? = null,
    /** 온보딩에서 이전 화면으로(상단 ‹). null이면 설정 화면은 [onCancel], 온보딩은 숨김. */
    private val onBack: (() -> Unit)? = null,
    /** 7단계: 회전 전 입력 중이던 값(저장하지 않은 draft). 없으면 저장소 값으로 시작. */
    initialDraft: BedtimeSettings? = null,
    private val onDone: (BedtimeSettings) -> Unit
) {
    private var draft = initialDraft ?: store.load()

    /** 지금 입력 중인 값(저장 전). 화면 회전 때 Bundle에 담는다(7단계). */
    fun currentDraft(): BedtimeSettings = draft
    private val bedtimeField = TimeWheelField(context, "목표 취침 시각", "선택해 주세요",
        suggestion = { null }, onClear = null, display = BedtimeSettings::formatBedtime) { draft = draft.copy(commonBedtime = it); render() }
    private val wakeField = TimeWheelField(context, "기상 시각", "선택해 주세요",
        suggestion = { LocalTime.of(7, 0) }, onClear = null) { draft = draft.copy(wakeTime = it); render() }
    private val dial = SleepDialView(context)
    private val errors = DesignKit.text(context, "", DesignTokens.Type.CAPTION, Palette.DANGER).apply {
        setPadding(0, DesignTokens.dp(context, 8f), 0, 0)
    }
    private val preview = DesignKit.text(context, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
        setPadding(0, DesignTokens.dp(context, 8f), 0, 0)
    }
    private val saveButton = DesignKit.primaryButton(context, "저장하기") { save() }

    val root: View

    init {
        val c = context
        val back: (() -> Unit)? = onBack ?: if (!onboarding) onCancel else null
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, back, step))
            addView(DesignKit.screenTitle(c, "수면 일정",
                "목표 취침 시각과 기상 시각을 정해 주세요. 두 시각 모두 필수이며, 기상이 자정을 넘어도 하나의 취침 구간으로 판단해요."))

            addView(DesignKit.card(c).apply {
                addView(dial)
                addView(bedtimeField.view)
                addView(DesignKit.divider(c))
                addView(wakeField.view)
            }, DesignKit.cardParams(c))

            addView(preview)
            addView(errors)
            addView(saveButton, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, page)
        render()
    }

    private fun render() {
        bedtimeField.show(draft.commonBedtime)
        wakeField.show(draft.wakeTime)
        dial.show(draft.commonBedtime, draft.wakeTime)
        val problems = draft.validate()
        errors.text = problems.joinToString("\n")
        errors.visibility = if (problems.isEmpty()) View.GONE else View.VISIBLE
        DesignKit.setEnabledStyle(saveButton, problems.isEmpty())
        preview.text = if (problems.isEmpty()) describeNext(draft, clock()) else ""
        preview.visibility = if (preview.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun save() {
        if (!draft.isComplete) return
        store.save(draft)
        onDone(draft)
    }

    companion object {
        private val DAY_TIME = DateTimeFormatter.ofPattern("M/d(E) HH:mm", Locale.KOREAN)

        /** "다음 목표: 12/1(화) 00:10 · 11/30(월) 23:40부터 판단 · 기상 12/1(화) 07:00" */
        fun describeNext(settings: BedtimeSettings, now: ZonedDateTime): String {
            val w = SleepWindows.next(settings, now) ?: return ""
            return "다음 목표 취침: ${w.target.format(DAY_TIME)}\n" +
                "취침 판단 시작: ${w.triggerStart.format(DAY_TIME)} · 기상: ${w.wake.format(DAY_TIME)}"
        }
    }
}
