package com.example.posturetosleep.ui.home

import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.ui.onboarding.OnboardingStore

/**
 * 참여자 화면이 읽는 값. 아직 연결이 없으면 null을 돌려주고 화면은 빈 상태 문구를 보여 준다.
 *
 * - 참여자 ID: 온보딩 저장소의 ID와 등록 상태(US-05).
 * - 실험 단계: main `AppState.phase`, 수집 서비스가 꺼져 있으면 main 단계 캐시.
 * - 목표 달성 기록: 집계 기준이 정해지지 않았다. 화면 꺼짐 기록을 수면 성공으로 세지 않는다.
 */
interface ParticipantInfoSource {
    fun participantId(): String?
    fun experimentPhase(): ExperimentPhase?
    /** 목표 달성 기록 요약 문구. 집계가 연결되기 전에는 null. */
    fun achievementSummary(): String?
}

/** 온보딩 로컬 ID는 기존 저장소에서 읽고, 실험 단계만 AppCore 정본에서 읽는다. */
class AppCoreParticipantInfo(
    private val store: OnboardingStore,
    private val core: AppCore,
    /** 수집 서비스가 꺼져 있으면 `AppState.phase`가 비므로 main 단계 캐시로 보조한다. */
    private val cachedPhase: () -> ExperimentPhase? = { null }
) : ParticipantInfoSource {
    override fun participantId(): String? {
        val p = store.load()
        val id = p.participantId ?: return null
        return "$id · ${com.example.posturetosleep.ui.onboarding.OnboardingFlow.registrationLabel(p.registration)}"
    }

    override fun experimentPhase(): ExperimentPhase? = core.state.value.phase ?: cachedPhase()

    override fun achievementSummary(): String? = null
}

/**
 * 개발자 모드에 보여 줄 실시간 값. 값이 없는 항목은 null(화면은 "값 없음").
 * 일반 경로 구현은 [com.example.posturetosleep.ui.dev.LiveDebugStatus](main `AppState`·`DeviceInputs` 읽기 전용, B 판정).
 */
interface DebugStatusSource {
    fun appState(): String?
    fun triggerConditions(): String?
    fun illuminanceMedian10s(): String?
    fun postureAngleDiff(): String?
    /** 지금 자세 영역(목표 안/밖)과 각도. */
    fun postureZone(): String?
    /** 실제 개입에 쓰는 가림 방식. */
    fun maskStatus(): String?
}

object NotConnectedDebugStatus : DebugStatusSource {
    override fun appState(): String? = null
    override fun triggerConditions(): String? = null
    override fun illuminanceMedian10s(): String? = null
    override fun postureAngleDiff(): String? = null
    override fun postureZone(): String? = null
    override fun maskStatus(): String? = null
}

/**
 * 최초 실행 순서(진행 표시용). 저장된 ID와 설정을 복원할 수 있으면 다음 실행부터 바로 홈으로 들어간다.
 */
enum class OnboardingStep(val title: String) {
    CONSENT("실험 안내·동의"),
    PARTICIPANT_ID("참여자 ID 입력"),
    BEDTIME("목표 취침·기상 시각"),
    HOME_LOCATION("집 위치·권한"),
    REGISTER("등록 및 측정 시작")
}

/** 실험 단계 표시 문구. 값이 없으면 "상태 확인 전". */
fun phaseLabel(phase: ExperimentPhase?): String = when (phase) {
    null -> "상태 확인 전"
    ExperimentPhase.MEASURING -> "자세 측정 중"
    ExperimentPhase.ANALYZING -> "자세 분석 중"
    ExperimentPhase.FAILED -> "연구자 확인 중"
    ExperimentPhase.INTERVENING -> "개입 기간"
}
