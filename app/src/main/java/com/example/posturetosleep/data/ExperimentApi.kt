package com.example.posturetosleep.data

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector

/** 전송 DTO에는 집 좌표·실제 GPS 위치·지오펜스 상태를 넣지 않는다. */
enum class CollectionPhase { MEASURING, INTERVENING }

data class SensorSampleUpload(
    val sampleId: String,
    val participantId: String,
    val sessionId: String?,
    val occurredAt: String,
    /** 화면 내용 축 중력. [displayRotation]이 null이면 기기 축 원시 값. */
    val gravity: GravityVector,
    val illuminanceLux: Double?,
    val collectionPhase: CollectionPhase,
    val bedState: BedState,
    val displayRotation: Int? = null,
    val schemaVersion: Int = 1
)

data class InterventionEventUpload(
    val eventId: String,
    val participantId: String,
    val sessionId: String?,
    val eventType: String,
    val occurredAt: String,
    val payload: Map<String, Any?>,
    val schemaVersion: Int = 1
)

data class ExperimentSnapshot(
    val participantId: String,
    val phase: ExperimentPhase,
    val phaseUpdatedAt: String?,
    val analysisRetryCount: Int,
    val analysisLastError: String?,
    val analysisLastAttemptAt: String?,
    val selectedCandidateId: String?
)

data class PostureCandidate(
    val candidateId: String,
    val participantId: String,
    val representativeGravity: GravityVector,
    val frequency: Int,
    val lastObservedOn: String,
    val analysisVersion: String
)

/** C의 Supabase 계약. A는 적재·단계 조회, B는 등록·후보 조회·선택에 사용한다. */
interface ExperimentApi {
    suspend fun registerParticipant(participantId: String, targetBedtime: String, wakeTime: String)
    /** 등록 뒤 바뀐 목표 취침·기상 시각("HH:mm")을 서버에 덮어쓴다. 같은 값을 다시 보내도 결과는 같다. */
    suspend fun updateSchedule(participantId: String, targetBedtime: String, wakeTime: String)
    suspend fun startMeasurement(participantId: String): String
    suspend fun getExperiment(participantId: String): ExperimentSnapshot
    suspend fun getCandidates(participantId: String): List<PostureCandidate>
    suspend fun selectCandidate(participantId: String, candidateId: String): String
    /** 이번 요청으로 새로 적재된 UUID만 반환한다. 이미 있던 UUID는 빠지며 [findSamples]로 확인한다. */
    suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String>
    /** 이번 요청으로 새로 적재된 UUID만 반환한다. 이미 있던 UUID는 빠지며 [findEvents]로 확인한다. */
    suspend fun insertEvents(events: List<InterventionEventUpload>): Set<String>
    suspend fun findSamples(sampleIds: Collection<String>): List<SensorSampleUpload>
    suspend fun findEvents(eventIds: Collection<String>): List<InterventionEventUpload>
}
