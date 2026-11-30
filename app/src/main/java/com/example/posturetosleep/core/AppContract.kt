package com.example.posturetosleep.core

import kotlinx.coroutines.flow.StateFlow

enum class HomeState { HOME, AWAY, UNKNOWN }
enum class BedState { IN_BED, OUT_OF_BED, UNKNOWN }
enum class ExperimentPhase { MEASURING, ANALYZING, FAILED, INTERVENING }
enum class SessionState { IDLE, CONFIRMATION, ACTIVE, PAUSED, CANCELLED_TODAY, CLOSED }
enum class InterventionStage { GUIDING, OBSCURING }

/** Android 기기 X/Y/Z축의 원시 중력 벡터. 단위: m/s². */
data class GravityVector(val x: Double, val y: Double, val z: Double)

/**
 * 확정된 목표 자세. 오프라인에서 앱을 다시 열어도 화면 액션이 쓸 수 있도록 A가 후보 ID와 X/Y/Z를
 * 로컬에 저장해 두고 돌려준다.
 *
 * @property isExplicit 참여자가 직접 고른 자세면 true, 선택하지 않아 기본 후보를 쓰면 false.
 */
data class TargetPosture(
    val candidateId: String,
    val gravity: GravityVector,
    val isExplicit: Boolean
)

data class AppState(
    val phase: ExperimentPhase?,
    val home: HomeState,
    val bed: BedState,
    val gravity: GravityVector?,
    val triggerSatisfied: Boolean,
    val session: SessionState,
    val sessionId: String?,
    val selectedTarget: TargetPosture? // 미선택이고 기본 후보도 없으면 null
)

sealed interface AppCommand {
    data object AcceptIntervention : AppCommand
    data object DeclineIntervention : AppCommand
    data object Pause : AppCommand
    data object Resume : AppCommand
    data object CancelToday : AppCommand
    data class StageChanged(val from: InterventionStage, val to: InterventionStage) : AppCommand
    data object TargetPostureHeld : AppCommand
    /**
     * 목표 자세를 확정했다. 선택 RPC가 성공한 뒤에 보낸다. [gravity]는 후보의 대표 X/Y/Z다.
     * 기본 후보(참여자가 선택하지 않았을 때 정렬 첫 후보)를 저장할 때는 [isExplicit]을 false로 보낸다.
     */
    data class CandidateSelected(
        val candidateId: String,
        val gravity: GravityVector,
        val isExplicit: Boolean = true
    ) : AppCommand
}

/** A가 구현하고 B가 읽기 및 명령 전달에 사용한다. */
interface AppCore {
    val state: StateFlow<AppState>
    suspend fun dispatch(command: AppCommand)
}
