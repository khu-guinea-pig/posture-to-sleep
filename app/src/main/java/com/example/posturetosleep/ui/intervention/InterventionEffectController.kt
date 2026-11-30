package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState

/** 화면에 적용할 효과의 한 시점 값. */
data class EffectState(
    /** 세션이 ACTIVE이고 목표 자세가 있어 효과를 적용하는 중인지. */
    val effectsOn: Boolean,
    val stage: InterventionStage,
    /** 마지막으로 계산한 유효 각도. 유효한 센서값을 아직 받지 않았으면 null. */
    val angleDegrees: Double?,
    /** 1.0 = 원래 채도, 0.0 = 완전 흑백. */
    val saturation: Double,
    /** 0.0~1.0 점진적 화면 가림 진행률. */
    val obscureProgress: Double,
    /**
     * 단계식 자세 알림([PostureAlertTracker]). 경고 = 테두리, 흑백 = 휴대폰 기본 흑백.
     * 효과가 꺼져 있으면 항상 [AlertLevel.NONE]. 가림 중에도 현재 자세를 따라 바뀐다.
     */
    val level: AlertLevel = AlertLevel.NONE
)

/**
 * B의 화면 액션 상태 계산. Android·센서·서버에 의존하지 않는 순수 로직이다.
 *
 * 입력은 모두 호출자가 넣는다. 나중에 실제 데이터로 바꿀 때 이 클래스는 그대로 둔다.
 * - 세션 상태: [onSessionChanged] ← A의 `AppState.session`
 * - 현재 자세: [onDeviation] ← [BodyFrame]·[PostureDeviation] 판정값 (회전 벡터는 A가 넘겨줘야 함)
 *   또는 [onGravity] ← A의 `AppState.gravity` (중력만 쓰는 이전 방식, 전체 각도)
 * - 목표 자세: [setTarget] ← 선택한 후보의 `representativeGravity`
 * - 30초 유지 완료: [onHoldCompleted] ← A의 유지 완료 신호 (형태 미확정)
 * - 화면 켜짐·꺼짐: [onScreenOff]/[onScreenOn] ← A의 화면 상태 (AppState에 아직 없음)
 * - 시각: 모든 `nowMs`는 단조 증가 시계(`SystemClock.elapsedRealtime()`) 값
 *
 * 30초 유지 판정과 그 임계값은 A가 맡으므로 이 클래스에는 없다.
 */
class InterventionEffectController(
    private val saturationConfig: SaturationConfig = SaturationConfig(),
    /**
     * 가림 진행 시간을 따로 주지 않았을 때 쓰는 기본값(시험 화면용).
     * 실제로는 [onHoldCompleted]에 날짜가 붙은 목표 취침 시각까지 남은 시간([ObscureSchedule.durationMs])을 넘긴다.
     */
    private val obscureFullDurationMs: Long = DEFAULT_OBSCURE_FULL_DURATION_MS,
    /** [시험값] 단계식 경계(경고 15°/30°, 흑백 20°/40°, 0.5초 지연). */
    alertConfig: AlertConfig = AlertConfig()
) {
    private val alert = PostureAlertTracker(alertConfig)

    init {
        require(obscureFullDurationMs > 0) { "obscureFullDurationMs must be > 0" }
    }

    /** 이번 가림의 진행 시간(ms). 가림이 시작될 때 정해진다. */
    private var obscureDurationMs: Long = obscureFullDurationMs

    var session: SessionState = SessionState.IDLE
        private set
    var target: GravityVector? = null
        private set

    private var stage = InterventionStage.GUIDING
    private var lastAngle: Double? = null
    private var lastSaturation = FULL_SATURATION
    private var obscureStartedAtMs: Long? = null
    /** 화면이 꺼지기 직전 상태. 다시 켜졌을 때 첫 화면을 이 값으로 복원한다. */
    private var screenOffSnapshot: EffectState? = null

    /**
     * 목표 자세를 바꾼다. 개입 진행 중이면 거부하고 false를 돌려준다.
     * [시험안] 잠금 규칙은 팀 합의 전 B의 제안이다([isTargetLocked]).
     */
    fun setTarget(newTarget: GravityVector?): Boolean {
        if (isTargetLocked(session)) return false
        target = newTarget
        clearPostureReading()
        return true
    }

    /**
     * 세션 상태가 바뀌면 화면 효과를 처음 상태로 돌린다.
     * - [문서 US-07] Pause: 화면 효과 중단. Resume: 가림 진행률 0, 현재 자세 재판정.
     * - [main 기준] 일시정지·재개는 개입 단계를 유지한다(`SessionMachine.resume`은 단계를 바꾸지 않는다).
     *   2단계(OBSCURING)에서 재개하면 단계는 그대로이고 가림만 0%부터 다시 시작한다([restartObscuring]).
     * - 그 밖의 변화(새 세션·종료·당일 취소 등)는 1단계(GUIDING)로 돌린다.
     */
    fun onSessionChanged(newSession: SessionState) {
        if (newSession == session) return
        val keepStage = newSession == SessionState.PAUSED ||
            (session == SessionState.PAUSED && newSession == SessionState.ACTIVE)
        session = newSession
        if (!keepStage) stage = InterventionStage.GUIDING
        obscureStartedAtMs = null
        screenOffSnapshot = null
        clearPostureReading()
    }

    /**
     * 최신 현재 자세를 반영한다.
     * - [시험안] null이면 마지막으로 적용한 채도를 유지한다.
     * - [시험안] 유효한 값을 한 번도 받지 않았다면 원래 채도에서 바꾸지 않는다.
     * - 가림 중에도 채도는 현재 각도를 따라 갱신하고, 단계·진행률은 건드리지 않는다.
     */
    fun onGravity(current: GravityVector?) {
        if (!isApplying()) return
        val goal = target ?: return
        val angle = current?.let { PostureAngle.degreesBetween(it, goal) } ?: return
        lastAngle = angle
        lastSaturation = SaturationCurve.saturationFor(angle, saturationConfig)
    }

    /**
     * [PostureDeviation]으로 계산한 판정값(20 = 경계)을 반영한다. [onGravity] 대신 쓴다.
     * 좌우·위아래 기준과 회전 벡터(몸 기준)를 쓰려면 이 경로를 쓴다. null 처리 규칙은 [onGravity]와 같다.
     * 단계식 알림도 여기서 함께 판정한다(null이면 단계를 바꾸지 않는다).
     * @param nowMs 단계 판정의 0.5초 지연을 재는 단조 증가 시계 값. 이 호출들끼리만 비교한다.
     */
    fun onDeviation(equivalentDegrees: Double?, nowMs: Long) {
        if (!isApplying()) return
        val angle = equivalentDegrees?.takeIf { it.isFinite() } ?: return
        lastAngle = angle
        lastSaturation = SaturationCurve.saturationFor(angle, saturationConfig)
        alert.update(angle / PostureDeviation.BOUNDARY_DEGREES, nowMs)
    }

    /**
     * 테스트용·A 연동용 30초 유지 완료 입력. GUIDING에서만 가림을 시작한다.
     * @param durationMs 이번 가림이 0%에서 100%가 되는 시간. 유지 완료 시각부터 날짜가 붙은 목표 취침
     *   시각까지 남은 시간([ObscureSchedule.durationMs])을 넘긴다. 0이면(목표가 이미 지남) 즉시 최대 가림.
     *   생략하면 생성자 기본값(시험 화면용).
     * @return 이번 호출로 GUIDING → OBSCURING이 일어났으면 true.
     *   (true일 때 `StageChanged`를 누가 보낼지는 A와 미확정)
     */
    fun onHoldCompleted(nowMs: Long, durationMs: Long = obscureFullDurationMs): Boolean {
        require(durationMs >= 0) { "durationMs must be >= 0" }
        if (!isApplying() || stage != InterventionStage.GUIDING) return false
        stage = InterventionStage.OBSCURING
        obscureStartedAtMs = nowMs
        obscureDurationMs = durationMs
        return true
    }

    /**
     * 재개 뒤 2단계 가림을 0%부터 다시 시작한다(US-07). [durationMs]는 재개 시각부터 이번 세션 목표 취침 시각까지.
     * 2단계가 아니거나 이미 다시 시작했으면 false.
     */
    fun restartObscuring(nowMs: Long, durationMs: Long): Boolean {
        require(durationMs >= 0) { "durationMs must be >= 0" }
        if (!isApplying() || stage != InterventionStage.OBSCURING || obscureStartedAtMs != null) return false
        obscureStartedAtMs = nowMs
        obscureDurationMs = durationMs
        return true
    }

    /**
     * [시험안] 자동 보류(일어나 앉음) 동안 멈춘 시간만큼 가림 시작 시각을 뒤로 민다.
     * 보류가 끝나면 보류 직전 진행률에서 이어 간다. (정식 일시정지는 재개 때 0부터 — 문서 규칙. 이 함수와 무관)
     * 자동 보류 판정(UprightHold)은 아직 이식하지 않았으며 도입 여부는 A·팀과 정한다. 지금은 부르는 곳이 없다.
     */
    fun shiftObscureClock(deltaMs: Long) {
        if (deltaMs <= 0) return
        obscureStartedAtMs = obscureStartedAtMs?.plus(deltaMs)
    }

    /**
     * 가림 진행률 = 가려진 면적 비율. 시작 시각부터 [obscureDurationMs]에 걸쳐 선형으로 0 → 1.
     * [시험안] 가림이 시작된 뒤에는 자세 이탈·복귀와 관계없이 진행률이 계속 증가한다.
     */
    fun stateAt(nowMs: Long): EffectState {
        if (!isApplying()) {
            return EffectState(
                effectsOn = false,
                stage = stage,
                angleDegrees = null,
                saturation = FULL_SATURATION,
                obscureProgress = 0.0
            )
        }
        val startedAt = obscureStartedAtMs
        val progress = if (stage == InterventionStage.OBSCURING && startedAt != null) {
            if (obscureDurationMs == 0L) 1.0
            else ((nowMs - startedAt).toDouble() / obscureDurationMs).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return EffectState(
            effectsOn = true,
            stage = stage,
            angleDegrees = lastAngle,
            saturation = lastSaturation,
            obscureProgress = progress,
            level = alert.level
        )
    }

    /**
     * 화면이 꺼질 때 부른다. 꺼지기 직전 상태를 기억한다.
     * [문서] ACTIVE 중 30분 연속 꺼지면 A가 CLOSED로 바꾼다(B는 [onSessionChanged]로 해제).
     * PAUSED 중에는 화면 꺼짐으로 종료하지 않으며, 효과도 꺼져 있으므로 기억할 것이 없다.
     */
    fun onScreenOff(nowMs: Long) {
        screenOffSnapshot = if (isApplying()) stateAt(nowMs) else null
    }

    /**
     * 30분 전에 화면이 다시 켜졌을 때 부른다. 같은 세션이므로 새 세션·수락 알림을 만들지 않는다.
     * @return 첫 화면에 그릴 상태(꺼지기 직전 단계·채도·가림 진행률). 기억한 상태가 없으면 null.
     *   이후 프레임은 [stateAt]으로 최신 자세와 기존 목표 시각을 다시 반영한다. 목표가 이미 지났고
     *   2단계였다면 [stateAt]의 진행률이 1이 되어 최대 가림이 적용된다.
     */
    fun onScreenOn(nowMs: Long): EffectState? {
        val snapshot = screenOffSnapshot
        screenOffSnapshot = null
        return snapshot?.takeIf { isApplying() }
    }

    private fun isApplying(): Boolean = session == SessionState.ACTIVE && target != null

    private fun clearPostureReading() {
        lastAngle = null
        lastSaturation = FULL_SATURATION
        alert.reset()
    }

    companion object {
        const val FULL_SATURATION = 1.0
        const val DEFAULT_OBSCURE_FULL_DURATION_MS = 5 * 60 * 1000L

        private val TARGET_LOCKED_SESSIONS = setOf(
            SessionState.CONFIRMATION,
            SessionState.ACTIVE,
            SessionState.PAUSED
        )

        /** [시험안] 알림 표시·개입·일시정지 중에는 목표 자세를 바꿀 수 없다. 팀 합의 필요. */
        fun isTargetLocked(session: SessionState): Boolean = session in TARGET_LOCKED_SESSIONS
    }
}
