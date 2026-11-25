package com.example.posturetosleep.core

import kotlinx.coroutines.flow.StateFlow

enum class HomeState { HOME, AWAY, UNKNOWN }
enum class BedState { IN_BED, OUT_OF_BED, UNKNOWN }
enum class ExperimentPhase { MEASURING, ANALYZING, FAILED, INTERVENING }
enum class SessionState { IDLE, CONFIRMATION, ACTIVE, PAUSED, CANCELLED_TODAY, CLOSED }
enum class InterventionStage { GUIDING, OBSCURING }

/** Android 기기 X/Y/Z축의 원시 중력 벡터. 단위: m/s². */
data class GravityVector(val x: Double, val y: Double, val z: Double)

data class AppState(
    val phase: ExperimentPhase?,
    val home: HomeState,
    val bed: BedState,
    val gravity: GravityVector?,
    val triggerSatisfied: Boolean,
    val session: SessionState,
    val sessionId: String?,
    val selectedCandidateId: String?
)

sealed interface AppCommand {
    data object AcceptIntervention : AppCommand
    data object DeclineIntervention : AppCommand
    data object Pause : AppCommand
    data object Resume : AppCommand
    data object CancelToday : AppCommand
    data class StageChanged(val from: InterventionStage, val to: InterventionStage) : AppCommand
    data object TargetPostureHeld : AppCommand
    data class CandidateSelected(val candidateId: String) : AppCommand
}

/** A가 구현하고 B가 읽기 및 명령 전달에 사용한다. */
interface AppCore {
    val state: StateFlow<AppState>
    suspend fun dispatch(command: AppCommand)
}
