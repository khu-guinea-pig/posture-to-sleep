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
    val obscureProgress: Double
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
 * - 시각: 모든 `nowMs`는 단조 증가 시계(`SystemClock.elapsedRealtime()`) 값
 *
 * 30초 유지 판정과 그 임계값은 A가 맡으므로 이 클래스에는 없다.
 */
class InterventionEffectController(
    private val saturationConfig: SaturationConfig = SaturationConfig(),
    /**
     * 가림 진행 시간을 따로 주지 않았을 때 쓰는 기본값(시험 화면용).
     * 실제로는 [onHoldCompleted]에 목표 취침 시각까지 남은 시간([ObscureSchedule.durationMs])을 넘긴다.
     */
    private val obscureFullDurationMs: Long = DEFAULT_OBSCURE_FULL_DURATION_MS
) {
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
     * - [문서] Pause: 화면 효과 중단. Resume: 가림 진행률 0, 현재 자세 재판정.
     * - [문서] CancelToday: 화면 효과 해제.
     * - [시험안] Resume 후 단계는 GUIDING으로 돌아간다고 가정. 문서에 정해지지 않았다.
     */
    fun onSessionChanged(newSession: SessionState) {
        if (newSession == session) return
        session = newSession
        stage = InterventionStage.GUIDING
        obscureStartedAtMs = null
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
     */
    fun onDeviation(equivalentDegrees: Double?) {
        if (!isApplying()) return
        val angle = equivalentDegrees?.takeIf { it.isFinite() } ?: return
        lastAngle = angle
        lastSaturation = SaturationCurve.saturationFor(angle, saturationConfig)
    }

    /**
     * 테스트용·A 연동용 30초 유지 완료 입력. GUIDING에서만 가림을 시작한다.
     * @param durationMs 이번 가림이 0%에서 100%가 되는 시간. [B 제안] 유지 완료 시각부터 목표 취침
     *   시각까지 남은 시간([ObscureSchedule.durationMs])을 넘긴다. 생략하면 생성자 기본값.
     * @return 이번 호출로 GUIDING → OBSCURING이 일어났으면 true.
     *   (true일 때 `StageChanged`를 누가 보낼지는 A와 미확정)
     */
    fun onHoldCompleted(nowMs: Long, durationMs: Long = obscureFullDurationMs): Boolean {
        require(durationMs > 0) { "durationMs must be > 0" }
        if (!isApplying() || stage != InterventionStage.GUIDING) return false
        stage = InterventionStage.OBSCURING
        obscureStartedAtMs = nowMs
        obscureDurationMs = durationMs
        return true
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
            ((nowMs - startedAt).toDouble() / obscureDurationMs).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return EffectState(
            effectsOn = true,
            stage = stage,
            angleDegrees = lastAngle,
            saturation = lastSaturation,
            obscureProgress = progress
        )
    }

    private fun isApplying(): Boolean = session == SessionState.ACTIVE && target != null

    private fun clearPostureReading() {
        lastAngle = null
        lastSaturation = FULL_SATURATION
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
