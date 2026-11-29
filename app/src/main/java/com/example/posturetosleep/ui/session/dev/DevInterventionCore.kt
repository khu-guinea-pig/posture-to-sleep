package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.candidate.CandidateLoad
import com.example.posturetosleep.ui.candidate.CandidateRepository
import com.example.posturetosleep.ui.candidate.SelectResult
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.session.HoldStatus
import com.example.posturetosleep.ui.session.InterventionClock
import com.example.posturetosleep.ui.session.InterventionSource
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindow
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime

/** [개발자 시험 전용] 가짜 시계: 벽시계(KST)와 단조 증가 시계를 함께 앞당긴다. */
class DevClock(private var start: ZonedDateTime) : InterventionClock {
    private var monoMs = 0L
    override fun mono(): Long = monoMs
    override fun wall(): ZonedDateTime = start.plusNanos(monoMs * 1_000_000)
    fun advance(ms: Long) { monoMs += ms }
    fun reset(newStart: ZonedDateTime) { start = newStart; monoMs = 0L }
}

/**
 * [개발자 시험 전용] 가짜 A(5단계). 실제 AppCore·서버·사용자 데이터와 연결하지 않는다.
 * 기존 시험 화면의 FakeCore 규칙(문서 5.2)을 새로 옮겨 적었다(기존 InterventionFlowScreen은 그대로 둔다).
 * - 트리거: 단계 INTERVENING + 조건 충족 + 취침 구간 안 + 거절 후 10분 경과 → CONFIRMATION
 * - 수락: 새 세션 ID, ACTIVE, 이번 구간 목표 시각을 세션 목표로 / 거절: IDLE, 10분 뒤 재평가
 * - Pause/Resume/CancelToday, ACTIVE 중 화면 30분 연속 꺼짐 → CLOSED
 * - 30초 유지(가짜 A 규칙): 판정값이 [HOLD_MAX_DEGREES] 이하인 동안 가짜 시계로 쌓고, 벗어나면 0. 재개하면 0부터.
 * 이벤트는 [log]로 "A가 남길 기록(시험)"만 보여 준다. 저장하지 않는다.
 */
class DevInterventionCore(val clock: DevClock, private val log: (String) -> Unit) : InterventionSource {
    override val isTest: Boolean get() = true

    var triggerOk = true
    var phaseIntervening = true
    var session = SessionState.IDLE
        private set
    var sessionId: String? = null
        private set
    private var target: ZonedDateTime? = null
    private var retryAt: ZonedDateTime? = null
    private var window: SleepWindow? = null
    private var screenOn = true
    private var offSinceMono: Long? = null
    private var counter = 0
    private var holdMs = 0L
    private var holdDone = false
    private var lastMono: Long? = null
    /** 시험 화면이 넣는 자세 입력(센서). 없으면 슬라이더. */
    var posture: PostureInput? = null

    override fun state() = AppState(
        phase = if (phaseIntervening) ExperimentPhase.INTERVENING else ExperimentPhase.MEASURING,
        home = HomeState.HOME, bed = BedState.IN_BED, gravity = null,
        triggerSatisfied = triggerOk, session = session, sessionId = sessionId, selectedCandidateId = null
    )
    override fun sessionTarget(): ZonedDateTime? = target
    override fun screenOn(): Boolean = screenOn
    override fun postureInput(): PostureInput? = posture
    override fun hold(): HoldStatus = when {
        session != SessionState.ACTIVE -> HoldStatus.Progress(0)
        holdDone -> HoldStatus.Completed
        else -> HoldStatus.Progress(holdMs)
    }

    /** 한 틱: 트리거·화면 꺼짐 종료·유지 시간을 진행한다. [deviation]은 이번 판정값(20 = 경계). */
    fun evaluate(settings: BedtimeSettings, deviation: Double?) {
        val now = clock.wall()
        val mono = clock.mono()
        val dt = lastMono?.let { (mono - it).coerceAtLeast(0) } ?: 0L
        lastMono = mono
        if (session == SessionState.IDLE && phaseIntervening && triggerOk) {
            val w = SleepWindows.current(settings, now)
            val retry = retryAt
            if (w != null && (retry == null || !now.isBefore(retry))) {
                window = w
                session = SessionState.CONFIRMATION
                log("A(시험): CONFIRMATION_SHOWN (session_id 없음)")
            }
        }
        val since = offSinceMono
        if (session == SessionState.ACTIVE && since != null && mono - since >= SCREEN_OFF_CLOSE_MS) {
            session = SessionState.CLOSED
            log("A(시험): SESSION_ENDED(SCREEN_OFF_30_MIN) → CLOSED")
        }
        if (session == SessionState.ACTIVE && screenOn && !holdDone) {
            holdMs = if (deviation != null && deviation <= HOLD_MAX_DEGREES) holdMs + dt else 0L
            if (holdMs >= HoldStatus.REQUIRED_MS) {
                holdDone = true
                log("A(시험): 30초 유지 판정 완료")
            }
        }
    }

    fun completeHoldNow() {
        if (session == SessionState.ACTIVE && !holdDone) { holdDone = true; log("A(시험): 30초 유지 즉시 완료(버튼)") }
    }

    fun setScreen(on: Boolean) {
        screenOn = on
        offSinceMono = if (!on && session == SessionState.ACTIVE) clock.mono() else null
        log(if (on) "A(시험): SCREEN_TURNED_ON" else "A(시험): SCREEN_TURNED_OFF")
    }

    fun screenOffMinutes(): Double? = offSinceMono?.let { (clock.mono() - it) / 60_000.0 }
    fun holdSeconds(): Double = holdMs / 1000.0

    override fun dispatch(command: AppCommand) {
        log("B → A: ${command.javaClass.simpleName}" + if (command is AppCommand.StageChanged) "(${command.from} → ${command.to})" else "")
        when (command) {
            AppCommand.AcceptIntervention -> if (session == SessionState.CONFIRMATION) {
                sessionId = "test-s${++counter}"
                target = window?.target
                session = SessionState.ACTIVE
                retryAt = null
                resetHold()
                log("A(시험): SESSION_STARTED, CONFIRMATION_RESPONDED(ACCEPT), INTERVENTION_STARTED → ACTIVE ($sessionId)")
            }
            AppCommand.DeclineIntervention -> if (session == SessionState.CONFIRMATION) {
                session = SessionState.IDLE
                retryAt = clock.wall().plusMinutes(10)
                log("A(시험): CONFIRMATION_RESPONDED(DECLINE), 세션 없음, 10분 뒤 재평가")
            }
            AppCommand.Pause -> if (session == SessionState.ACTIVE) {
                session = SessionState.PAUSED
                offSinceMono = null
                log("A(시험): INTERVENTION_PAUSED (수집·효과·30초/30분 판정 중단)")
            }
            AppCommand.Resume -> if (session == SessionState.PAUSED) {
                session = SessionState.ACTIVE
                offSinceMono = if (!screenOn) clock.mono() else null
                resetHold()
                log("A(시험): INTERVENTION_RESUMED (같은 세션, 유지·가림 0부터)")
            }
            AppCommand.CancelToday -> if (session == SessionState.ACTIVE || session == SessionState.PAUSED) {
                session = SessionState.CANCELLED_TODAY
                log("A(시험): INTERVENTION_CANCELLED_TODAY, SESSION_ENDED(CANCELLED_TODAY)")
            }
            AppCommand.TargetPostureHeld -> log("A(시험): TARGET_POSTURE_HELD(held_duration_ms=30000)")
            is AppCommand.StageChanged -> log("A(시험): INTERVENTION_STAGE_CHANGED(${command.from} → ${command.to})")
            is AppCommand.CandidateSelected -> Unit
        }
    }

    /** 다음 날(IDLE). */
    fun resetDay() {
        session = SessionState.IDLE
        sessionId = null
        target = null
        retryAt = null
        offSinceMono = null
        resetHold()
    }

    private fun resetHold() {
        holdMs = 0L
        holdDone = false
    }

    companion object {
        /** [가짜 A 규칙] 이 판정값(경고 경계 15°) 이하를 유지하면 시간을 쌓는다. 실제 기준은 A가 정한다. */
        const val HOLD_MAX_DEGREES = 15.0
        /** [문서] ACTIVE 중 화면 30분 연속 꺼짐 → CLOSED. */
        const val SCREEN_OFF_CLOSE_MS = 30 * 60_000L
    }
}

/**
 * [개발자 시험 전용] 센서 좌표에 맞춘 시험 후보(바로 누우면 z ≈ −9.81). 서버·실제 데이터와 무관하다.
 * 선택은 이 객체 안에만 남는다(4단계 DevTestCandidates와 같은 원칙).
 */
class DevInterventionCandidates : CandidateRepository {
    private var selectedId: String? = null
    override val isTest: Boolean get() = true
    override suspend fun load(): CandidateLoad = CandidateLoad.Loaded(CANDIDATES.map { it.second }, selectedId)
    override suspend fun select(candidateId: String): SelectResult { selectedId = candidateId; return SelectResult.Saved }
    fun selectNow(candidateId: String) { selectedId = candidateId }
    fun loadNow(): CandidateLoad = CandidateLoad.Loaded(CANDIDATES.map { it.second }, selectedId)

    companion object {
        val CANDIDATES: List<Pair<String, PostureCandidate>> = listOf(
            "바로 누움" to candidate("t1", GravityVector(0.0, 0.0, -9.81), 40),
            "휴대폰 30° 세움" to candidate("t2", GravityVector(0.0, 4.905, -8.496), 30),
            "오른쪽 옆으로" to candidate("t3", GravityVector(-9.81, 0.0, 0.0), 20),
            "높은 베개 75°" to candidate("t4", GravityVector(-0.5222, 9.5068, -2.3633), 10)
        )

        private fun candidate(suffix: String, g: GravityVector, frequency: Int) = PostureCandidate(
            candidateId = "test-candidate-$suffix", participantId = "test", representativeGravity = g,
            frequency = frequency, lastObservedOn = "2026-11-20", analysisVersion = "test"
        )
    }
}
