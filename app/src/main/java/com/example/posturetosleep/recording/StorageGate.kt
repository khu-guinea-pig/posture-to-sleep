package com.example.posturetosleep.recording

import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.SessionState
import java.time.LocalTime

/** 진행 중인 세션의 상태와 ID. */
data class SessionInfo(val state: SessionState, val sessionId: String?)

/** 저장 조건에 쓰는 참여자 설정. 값이 없으면 아직 입력하지 않은 것이다. */
data class RecorderSettings(
    val participantId: String? = null,
    val bedtime: LocalTime? = null,
    val wakeTime: LocalTime? = null
)

data class StorageContext(
    val phase: ExperimentPhase?,
    val nowLocalTime: LocalTime,
    val settings: RecorderSettings,
    val home: HomeState,
    val session: SessionInfo?
)

/** 저장하지 않는 이유. 디버그 화면과 로그에서 왜 저장이 멈췄는지 알아보는 데 쓴다. */
enum class BlockReason(val label: String) {
    NO_PARTICIPANT("참여자 ID 없음"),
    NO_SLEEP_TIME("취침·기상 시각 없음"),
    PHASE_NOT_COLLECTING("실험 단계가 측정·개입이 아님"),
    NOT_HOME("집 안이 아님(HOME 아님)"),
    OUTSIDE_WINDOW("취침 구간 밖"),
    SESSION_PAUSED_OR_CANCELLED("세션이 일시정지·당일 취소")
}

data class GateDecision(val allowed: Boolean, val reason: BlockReason? = null) {
    companion object {
        val ALLOWED = GateDecision(true)
        fun blocked(reason: BlockReason) = GateDecision(false, reason)
    }
}

/**
 * 샘플과 화면 이벤트를 저장해도 되는 조건(저장 범위는 C와 합의한 내용이다).
 *
 * 둘 다 실험 단계가 측정 또는 개입이고, 취침 30분 전 ~ 기상 시각 안이며, 집 안 여부가 `HOME`일 때만
 * 저장한다. 집 밖이거나 위치 권한이 없어서 알 수 없을 때(`UNKNOWN`)도 저장하지 않는다. 샘플은 여기에
 * 더해 세션이 일시정지·당일 취소가 아니어야 한다(문서의 일시정지·당일 취소 규칙). 화면이 꺼졌는지는
 * 유예 버퍼([ScreenGraceBuffer])가 따로 다룬다.
 */
object StorageGate {

    fun forEvents(ctx: StorageContext): GateDecision {
        val settings = ctx.settings
        if (settings.participantId == null) return GateDecision.blocked(BlockReason.NO_PARTICIPANT)
        val bedtime = settings.bedtime
        val wakeTime = settings.wakeTime
        if (bedtime == null || wakeTime == null) return GateDecision.blocked(BlockReason.NO_SLEEP_TIME)
        if (ctx.phase != ExperimentPhase.MEASURING && ctx.phase != ExperimentPhase.INTERVENING) {
            return GateDecision.blocked(BlockReason.PHASE_NOT_COLLECTING)
        }
        if (ctx.home != HomeState.HOME) return GateDecision.blocked(BlockReason.NOT_HOME)
        if (!SleepWindow.contains(ctx.nowLocalTime, bedtime, wakeTime)) {
            return GateDecision.blocked(BlockReason.OUTSIDE_WINDOW)
        }
        return GateDecision.ALLOWED
    }

    fun forSamples(ctx: StorageContext): GateDecision {
        val base = forEvents(ctx)
        if (!base.allowed) return base
        val state = ctx.session?.state
        if (state == SessionState.PAUSED || state == SessionState.CANCELLED_TODAY) {
            return GateDecision.blocked(BlockReason.SESSION_PAUSED_OR_CANCELLED)
        }
        return GateDecision.ALLOWED
    }
}
