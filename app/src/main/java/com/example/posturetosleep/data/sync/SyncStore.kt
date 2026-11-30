package com.example.posturetosleep.data.sync

import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.local.EventDao
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SensorSampleDao
import com.example.posturetosleep.data.local.SensorSampleEntity
import com.example.posturetosleep.data.local.SyncStatus

/** [SyncEngine]이 쓰는 로컬 저장소. Room 구현([RoomSyncStore])과 테스트용 가짜 구현을 바꿔 끼울 수 있게 작게 둔다. */
interface SyncStore {
    /** 전송 대기 샘플을 오래된 것부터 최대 [limit]개. */
    suspend fun pendingSamples(limit: Int): List<SensorSampleEntity>
    suspend fun markSamples(ids: List<String>, status: SyncStatus)
    suspend fun addSampleAttempts(ids: List<String>)
    suspend fun countSamples(participantId: String, status: SyncStatus, phase: CollectionPhase): Int
    suspend fun countSamples(status: SyncStatus): Int

    suspend fun pendingEvents(limit: Int): List<EventEntity>
    suspend fun markEvents(ids: List<String>, status: SyncStatus)
    suspend fun addEventAttempts(ids: List<String>)
    suspend fun countEvents(status: SyncStatus): Int
    suspend fun countEventsOfType(participantId: String, type: EventType): Int
    suspend fun eventsOfTypeSince(type: EventType, sinceUtc: String): List<EventEntity>
    suspend fun addEvent(event: EventEntity)
}

class RoomSyncStore(
    private val samples: SensorSampleDao,
    private val events: EventDao
) : SyncStore {
    override suspend fun pendingSamples(limit: Int) = samples.batchByStatus(SyncStatus.PENDING, limit)
    override suspend fun markSamples(ids: List<String>, status: SyncStatus) = samples.updateStatus(ids, status)
    override suspend fun addSampleAttempts(ids: List<String>) = samples.incrementAttempts(ids)
    override suspend fun countSamples(participantId: String, status: SyncStatus, phase: CollectionPhase) =
        samples.countFor(participantId, status, phase)
    override suspend fun countSamples(status: SyncStatus) = samples.countByStatus(status)

    override suspend fun pendingEvents(limit: Int) = events.batchByStatus(SyncStatus.PENDING, limit)
    override suspend fun markEvents(ids: List<String>, status: SyncStatus) = events.updateStatus(ids, status)
    override suspend fun addEventAttempts(ids: List<String>) = events.incrementAttempts(ids)
    override suspend fun countEvents(status: SyncStatus) = events.count(status)
    override suspend fun countEventsOfType(participantId: String, type: EventType) =
        events.countOfType(participantId, type)
    override suspend fun eventsOfTypeSince(type: EventType, sinceUtc: String) = events.ofTypeSince(type, sinceUtc)
    override suspend fun addEvent(event: EventEntity) {
        events.insert(event)
    }
}
