package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.SessionState

/** 화면에 적용할 효과의 한 시점 값. */
data class EffectState(
    /** 세션이 ACTIVE이고 목표 자세가 있어 효과를 적용하는 중인지. */
    val effectsOn: Boolean,
    /** 자세 영역. 처음 윈도우(판단 전)·효과 꺼짐이면 null. */
    val zone: PostureZone?,
    /** 마지막 판단 각도(°, 최근 윈도우 이동평균과 목표 사이). 판단하지 못했으면 null. */
    val angleDegrees: Double?,
    /** 윈도우 흩어짐(°, 표시용). */
    val spreadDegrees: Double? = null,
    /** 최근 윈도우 샘플 수. */
    val samples: Int = 0,
    /** 이번 판단 상태(처음 윈도우 수집 중·샘플 부족 등). */
    val status: ZoneStatus = ZoneStatus.WARMING_UP
) {
    /** 목표 밖: 휴대폰 흑백 + 3D 자세 안내. */
    val grayscale: Boolean get() = effectsOn && zone == PostureZone.OUTSIDE
    /** 목표 안: 컬러 + 네 모서리 가림. */
    val cornerMask: Boolean get() = effectsOn && zone == PostureZone.WITHIN

    companion object {
        val OFF = EffectState(effectsOn = false, zone = null, angleDegrees = null)
    }
}

/**
 * B의 화면 액션 상태 계산(11-30 개입 방식 변경). Android·센서·서버에 의존하지 않는 순수 로직이다.
 *
 * 개입 시간 동안 지금 자세에 따라 두 상태를 계속 오간다([PostureZoneTracker], 최근 윈도우 이동평균을 1초마다):
 * - 목표 밖(15° 초과) → 흑백 + 3D 안내 / 목표 안(목표 밖에서는 10° 이하로 돌아와야) → 컬러 + 네 모서리 가림
 *   (12-01: 개발자 모드에서 15°/20°/25°/30°·히스테리시스 켬/끔을 시험한다, [ZoneThresholdSetting])
 * - 처음 윈도우는 수집만 하고 효과를 걸지 않는다(판단 전).
 * 이전 방식(30초 유지 → 2단계 점진적 가림, 테두리·20° 단계식 흑백)은 없앴다.
 *
 * 입력은 모두 호출자가 넣는다.
 * - 세션 상태: [onSessionChanged] ← A의 `AppState.session`
 * - 현재 자세: [onGravity] ← `AppState.gravity`를 화면 내용 축으로 돌린 값(새 값일 때만, [InterventionPresenter]가 돌린다). [개발자 시험] 각도 입력은 [onAngle]
 * - 목표 자세: [setTarget] ← 선택한 후보의 `representativeGravity`
 * - 화면 켜짐·꺼짐: [onScreenOff]/[onScreenOn]
 * - 시각: 모든 `nowMs`는 단조 증가 시계 값
 */
class InterventionEffectController(zoneConfig: ZoneConfig = ZoneConfig()) {
    val tracker = PostureZoneTracker(zoneConfig)

    var session: SessionState = SessionState.IDLE
        private set
    var target: GravityVector? = null
        private set

    /**
     * 목표 자세를 바꾼다. 개입 진행 중이면 거부하고 false를 돌려준다.
     * [시험안] 잠금 규칙은 팀 합의 전 B의 제안이다([isTargetLocked]).
     */
    fun setTarget(newTarget: GravityVector?): Boolean {
        if (isTargetLocked(session)) return false
        target = newTarget
        tracker.reset()
        return true
    }

    /**
     * 세션 상태가 바뀌면 판정을 처음부터 한다(영역 OUTSIDE, 빈 윈도우).
     * [문서 US-07] 일시정지: 효과 해제. 재개: 같은 세션에서 현재 자세를 다시 판정한다.
     */
    fun onSessionChanged(newSession: SessionState) {
        if (newSession == session) return
        session = newSession
        tracker.reset()
    }

    /**
     * 틱마다 부른다. [newSample]은 이번에 새로 들어온 중력(화면 내용 축)이고, 새 값이 없으면 null을 넣는다
     * (같은 값을 다시 넣지 않는다). 판단은 1초마다 최근 윈도우 이동평균으로 한다.
     */
    fun onGravity(newSample: GravityVector?, nowMs: Long) {
        if (!isApplying()) return
        applyWindowSetting()
        tracker.update(newSample, target, nowMs)
    }

    /**
     * [개발자 시험] 슬라이더 각도(°)를 목표에서 그만큼 기운 중력으로 바꿔 같은 이동평균 경로에 넣는다.
     * 그래서 슬라이더도 처음 윈도우 수집·1초 판단·히스테리시스를 그대로 따른다.
     */
    fun onAngle(angleDegrees: Double?, nowMs: Long) {
        if (!isApplying()) return
        val goal = target ?: return
        applyWindowSetting()
        tracker.update(angleDegrees?.takeIf { it.isFinite() }?.let { tilted(goal, it) }, goal, nowMs)
    }

    /** 만들 때 받은 기준(개발자 조절값이 없으면 이 값으로 판단한다). */
    private val baseThresholds = zoneConfig.enterOutsideDegrees to zoneConfig.returnWithinDegrees

    /** [개발자 모드] 윈도우 길이·기준 각도 조절 값이 있으면 반영한다. */
    private fun applyWindowSetting() {
        tracker.setWindowMs(ZoneWindowSetting.overrideMs ?: ZoneConfig.DEFAULT_WINDOW_MS)
        val (out, back) = if (ZoneThresholdSetting.isOverridden) ZoneThresholdSetting.thresholds() else baseThresholds
        tracker.setThresholds(out, back)
    }

    fun state(): EffectState {
        if (!isApplying()) return EffectState.OFF
        val r = tracker.last
        return EffectState(
            effectsOn = true,
            zone = r.zone,
            angleDegrees = r.angleDegrees,
            spreadDegrees = r.spreadDegrees,
            samples = r.samples,
            status = r.status
        )
    }

    /** 화면이 꺼지면 윈도우를 비운다(꺼진 동안의 자세는 쓰지 않는다). 영역은 유지한다. */
    fun onScreenOff() = tracker.clearWindow()

    /** 화면이 다시 켜지면 윈도우만큼 다시 모은 뒤 판단한다. 그동안 영역은 꺼지기 전 값을 유지한다. */
    fun onScreenOn() = tracker.clearWindow()

    private fun isApplying(): Boolean = session == SessionState.ACTIVE && target != null

    companion object {
        /** [goal]에서 [degrees]만큼 기운 방향(크기 9.81). 개발자 슬라이더용. */
        fun tilted(goal: GravityVector, degrees: Double): GravityVector {
            val n = Math.sqrt(goal.x * goal.x + goal.y * goal.y + goal.z * goal.z)
            val t = doubleArrayOf(goal.x / n, goal.y / n, goal.z / n)
            // 목표와 수직인 축: 목표와 가장 덜 나란한 기준축과의 외적
            val e = if (Math.abs(t[0]) < 0.9) doubleArrayOf(1.0, 0.0, 0.0) else doubleArrayOf(0.0, 1.0, 0.0)
            var px = t[1] * e[2] - t[2] * e[1]
            var py = t[2] * e[0] - t[0] * e[2]
            var pz = t[0] * e[1] - t[1] * e[0]
            val pn = Math.sqrt(px * px + py * py + pz * pz)
            px /= pn; py /= pn; pz /= pn
            val r = Math.toRadians(degrees)
            val c = Math.cos(r) * G
            val s = Math.sin(r) * G
            return GravityVector(t[0] * c + px * s, t[1] * c + py * s, t[2] * c + pz * s)
        }

        private const val G = 9.81

        private val TARGET_LOCKED_SESSIONS = setOf(
            SessionState.CONFIRMATION,
            SessionState.ACTIVE,
            SessionState.PAUSED
        )

        /** [시험안] 알림 표시·개입·일시정지 중에는 목표 자세를 바꿀 수 없다. 팀 합의 필요. */
        fun isTargetLocked(session: SessionState): Boolean = session in TARGET_LOCKED_SESSIONS
    }
}
