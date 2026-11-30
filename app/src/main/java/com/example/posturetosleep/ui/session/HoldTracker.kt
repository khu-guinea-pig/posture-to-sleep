package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.SessionState

/**
 * 목표 자세 30초 유지 판정(일반 경로). main 계약은 B가 30초 유지를 판단해 `TargetPostureHeld`를 보내게 되어 있다
 * (`SessionMachine`, data-contract 7.1). Android에 의존하지 않는 순수 로직이며 시각은 단조 증가 시계(ms)를 넣는다.
 *
 * - `ACTIVE`이고 화면이 켜져 있고 판정값이 [maxDegrees] 이하인 동안만 쌓는다. 벗어나면 0부터 다시 센다.
 * - `ACTIVE`가 아니면(일시정지 포함) 0으로 돌린다 → 재개하면 0부터(문서 US-07, 이전 경과는 합산하지 않음).
 * - 세션 ID가 바뀌면 처음부터.
 * - 틱 사이가 [maxStepMs]보다 길면(앱이 잠깐 멈춤 등) 그 공백은 유지 시간으로 세지 않는다.
 * - [requiredMs]에 닿으면 그 세션이 `ACTIVE`인 동안 [HoldStatus.Completed]를 유지한다(명령은 presenter가 한 번만 보낸다).
 *
 * [maxDegrees] 15는 B 시험값(경계 20의 0.75배 = 테두리 해제 기준, 개발자 시험의 가짜 A와 같은 값)이며 팀 확정값이 아니다.
 */
class HoldTracker(
    private val requiredMs: Long = HoldStatus.REQUIRED_MS,
    private val maxDegrees: Double = MAX_DEGREES,
    private val maxStepMs: Long = MAX_STEP_MS
) {
    private var sessionId: String? = null
    private var elapsedMs = 0L
    private var lastWithinMs: Long? = null
    private var done = false

    var status: HoldStatus = HoldStatus.Progress(0)
        private set

    fun update(session: SessionState, sessionId: String?, screenOn: Boolean, equivalentDegrees: Double?, nowMono: Long): HoldStatus {
        if (session != SessionState.ACTIVE || sessionId != this.sessionId) reset(sessionId)
        if (session != SessionState.ACTIVE) return HoldStatus.Progress(0).also { status = it }
        if (done) return HoldStatus.Completed.also { status = it }

        val within = screenOn && equivalentDegrees != null && equivalentDegrees.isFinite() && equivalentDegrees <= maxDegrees
        if (!within) {
            elapsedMs = 0L
            lastWithinMs = null
        } else {
            val last = lastWithinMs
            if (last != null) {
                val step = nowMono - last
                if (step in 0..maxStepMs) elapsedMs += step
            }
            lastWithinMs = nowMono
            if (elapsedMs >= requiredMs) done = true
        }
        status = if (done) HoldStatus.Completed else HoldStatus.Progress(elapsedMs, requiredMs)
        return status
    }

    private fun reset(newSessionId: String?) {
        sessionId = newSessionId
        elapsedMs = 0L
        lastWithinMs = null
        done = false
    }

    companion object {
        const val MAX_DEGREES = 15.0
        const val MAX_STEP_MS = 1_000L
    }
}
