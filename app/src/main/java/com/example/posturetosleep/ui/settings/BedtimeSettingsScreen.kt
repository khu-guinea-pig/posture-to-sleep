package com.example.posturetosleep.ui.settings

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 목표 취침·기상 시각 입력 화면(B).
 * - [onboarding] = true: 최초 실행. 두 시각을 모두 넣어야 완료할 수 있다(기본값 없음).
 * - [onboarding] = false: 설정 화면. 저장한 값을 불러와 수정한다.
 * 요일별 목표 취침 시각은 선택 입력이며 비워 두면 공통 시각을 쓴다(B 로컬, 서버에 보내지 않음).
 */
class BedtimeSettingsScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val onboarding: Boolean,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(SleepWindows.ZONE) },
    /** 설정 화면에서 저장하지 않고 나갈 때(취소 버튼). */
    private val onCancel: () -> Unit = {},
    private val onDone: (BedtimeSettings) -> Unit
) {
    private var draft = store.load()
    private val bedtimeField = TimeWheelField(context, "목표 취침 시각", "선택해 주세요",
        suggestion = { null }, onClear = null, display = BedtimeSettings::formatBedtime) { draft = draft.copy(commonBedtime = it); render() }
    private val wakeField = TimeWheelField(context, "기상 시각", "선택해 주세요",
        suggestion = { LocalTime.of(7, 0) }, onClear = null) { draft = draft.copy(wakeTime = it); render() }
    private val dayFields = DayOfWeek.entries.associateWith { day ->
        TimeWheelField(context, BedtimeSettings.koreanDay(day), "공통 시각 사용",
            suggestion = { draft.commonBedtime },
            onClear = { draft = draft.withWeekday(day, null); render() },
            display = BedtimeSettings::formatBedtime) { draft = draft.withWeekday(day, it); render() }
    }
    private val errors = text("").apply { setTextColor(Color.rgb(179, 38, 30)) }
    private val preview = text("")
    private val saveButton = button(if (onboarding) "완료" else "저장") { save() }

    val root: View = ScrollView(context).apply {
        fitsSystemWindows = true
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 48)
            addView(title(if (onboarding) "목표 취침·기상 시각을 정해 주세요" else "취침·기상 시각 설정"))
            addView(text("두 시각 모두 필수입니다. 기상 시각이 자정을 넘어도 하나의 취침 구간으로 판단합니다. " +
                "변경하면 다음 취침 판단부터 적용됩니다."))
            addView(bedtimeField.view)
            addView(wakeField.view)

            addView(title("요일별 목표 취침 시각 (선택)"))
            addView(text("비워 두면 위의 공통 시각을 씁니다. 요일은 그날 밤 기준이고, 00:00~11:59는 " +
                "다음 날 새벽으로 계산해요. 예: 금요일 02:00 → 토요일 새벽 2시. 이 값은 이 기기에만 저장돼요."))
            for (day in DayOfWeek.entries) addView(dayFields.getValue(day).view)
            addView(preview)
            addView(errors)
            addView(saveButton)
            if (!onboarding) addView(button("취소 (뒤로 가기)") { onCancel() })
        })
    }

    init {
        render()
    }

    private fun render() {
        bedtimeField.show(draft.commonBedtime)
        wakeField.show(draft.wakeTime)
        for ((day, field) in dayFields) field.show(draft.weekdayBedtimes[day])
        val problems = draft.validate()
        errors.text = problems.joinToString("\n")
        saveButton.isEnabled = problems.isEmpty()
        preview.text = if (problems.isEmpty()) describeNext(draft, clock()) else ""
    }

    private fun save() {
        if (!draft.isComplete) return
        store.save(draft)
        onDone(draft)
    }

    private fun title(value: String) = TextView(context).apply {
        text = value
        textSize = 19f
        setPadding(0, 28, 0, 8)
    }

    private fun text(value: String) = TextView(context).apply {
        text = value
        textSize = 15f
        setPadding(0, 8, 0, 8)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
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
