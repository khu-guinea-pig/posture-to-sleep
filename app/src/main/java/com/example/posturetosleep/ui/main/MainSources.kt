package com.example.posturetosleep.ui.main

import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 홈의 "목표 자세" 줄에 보여 줄 값. [연결 지점] main 계약의 `AppState.selectedTarget`
 * (`TargetPosture`)와 후보 선택(`PostureCandidate`, C 데이터)을 연결한다.
 * 연결 전에는 null을 돌려주고 화면은 "선택 전 · 후보 준비 중"으로 보여 준다. 가짜 후보를 만들지 않는다.
 */
fun interface TargetPostureSource {
    /** 선택한 목표 자세의 표시 이름. 없으면 null. */
    fun selectedLabel(): String?

    /** 후보가 준비됐는데 아직 직접 고르지 않았으면 true(홈 안내 카드). */
    fun candidatesReady(): Boolean = false
}

/**
 * main `AppState.selectedTarget`(A가 로컬에 저장·복원한 목표)을 홈 표시로 연결한다.
 * 후보 목록을 불러온 적이 있으면 목록과 같은 이름("자세 후보 A"), 아니면 선택 방식만 보여 준다. UUID는 보여 주지 않는다.
 */
class AppCoreTargetPosture(
    private val core: AppCore,
    private val labelOf: (String) -> String? = { null },
    /** 수집 서비스가 꺼져 있으면 `AppState.phase`가 비므로 main 단계 캐시로 보조한다. */
    private val cachedPhase: () -> com.example.posturetosleep.core.ExperimentPhase? = { null }
) : TargetPostureSource {
    override fun candidatesReady(): Boolean {
        val st = core.state.value
        return com.example.posturetosleep.ui.candidate.CandidateReadyRules
            .showHomeCard(st.phase ?: cachedPhase(), st.selectedTarget?.isExplicit == true)
    }

    override fun selectedLabel(): String? {
        val target = core.state.value.selectedTarget ?: return null
        val name = labelOf(target.candidateId) ?: "목표 자세"
        return if (target.isExplicit) "$name · 직접 선택" else "$name · 자동 선택"
    }
}

/**
 * 홈 상단 카드에 보여 줄 값. **기기에 저장한 수면 일정만**으로 계산한다(서버·통계 값 없음). 순수 로직.
 */
data class HomeSummary(
    /** 상단 날짜(예: "11월 28일 (토)"). */
    val todayLabel: String,
    /** 카드 제목: 취침 구간 안이면 "오늘의 목표 취침", 아니면 "다음 목표 취침". 설정 전이면 "목표 취침". */
    val cardTitle: String,
    /** 목표 취침 시각("23:30"). 설정 전이면 null. */
    val targetTime: String?,
    /** 목표 날짜("11월 28일 (토)"). */
    val targetDate: String?,
    /** 취침 판단 시작("22:30", 목표 30분 전). */
    val triggerStart: String?,
    /** 기상("07:00" 또는 날짜가 다르면 "11월 29일 (일) 07:00"). */
    val wake: String?,
    /** 지금 취침 구간(목표 30분 전 ~ 기상) 안인지. */
    val inWindow: Boolean
) {
    val isSet: Boolean get() = targetTime != null

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREAN)
        private val DATE_TIME = DateTimeFormatter.ofPattern("M월 d일 (E) HH:mm", Locale.KOREAN)

        fun from(settings: BedtimeSettings, now: ZonedDateTime): HomeSummary {
            val today = now.format(DATE)
            if (!settings.isComplete) return HomeSummary(today, "목표 취침", null, null, null, null, false)
            val current = SleepWindows.current(settings, now)
            val window = current ?: SleepWindows.next(settings, now)
                ?: return HomeSummary(today, "목표 취침", null, null, null, null, false)
            val wake = if (window.wake.toLocalDate() == window.target.toLocalDate()) window.wake.format(TIME)
            else window.wake.format(DATE_TIME)
            return HomeSummary(
                todayLabel = today,
                cardTitle = if (current != null) "오늘의 목표 취침" else "다음 목표 취침",
                targetTime = window.target.format(TIME),
                targetDate = window.target.format(DATE),
                triggerStart = window.triggerStart.format(TIME),
                wake = wake,
                inWindow = current != null
            )
        }
    }
}
