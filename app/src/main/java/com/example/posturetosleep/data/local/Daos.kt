package com.example.posturetosleep.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.CollectionPhase
import kotlinx.coroutines.flow.Flow

@Dao
interface SensorSampleDao {
    /** 같은 sampleId가 이미 있으면 무시한다(재삽입으로 원본을 바꾸지 않는다). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(sample: SensorSampleEntity): Long

    /** 여러 샘플을 한 트랜잭션으로 넣는다. 이미 있는 sampleId는 무시한다. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(samples: List<SensorSampleEntity>)

    @Query("SELECT COUNT(*) FROM sensor_sample")
    suspend fun countAll(): Int

    @Query("SELECT * FROM sensor_sample WHERE syncStatus = :status ORDER BY occurredAt ASC LIMIT :limit")
    suspend fun batchByStatus(status: SyncStatus, limit: Int): List<SensorSampleEntity>

    @Query("SELECT * FROM sensor_sample WHERE sampleId IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<SensorSampleEntity>

    @Query("UPDATE sensor_sample SET syncStatus = :status WHERE sampleId IN (:ids)")
    suspend fun updateStatus(ids: List<String>, status: SyncStatus)

    @Query("UPDATE sensor_sample SET syncStatus = :synced, receivedAt = :receivedAt WHERE sampleId = :sampleId")
    suspend fun markSynced(sampleId: String, receivedAt: String?, synced: SyncStatus = SyncStatus.SYNCED)

    @Query("UPDATE sensor_sample SET syncAttempts = syncAttempts + 1 WHERE sampleId IN (:ids)")
    suspend fun incrementAttempts(ids: List<String>)

    @Query("SELECT COUNT(*) FROM sensor_sample WHERE syncStatus = :status AND collectionPhase = :phase")
    suspend fun count(status: SyncStatus, phase: CollectionPhase): Int
}

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: EventEntity): Long

    @Query("SELECT COUNT(*) FROM event")
    suspend fun countAll(): Int

    /** 가장 최근 이벤트부터. 디버그 화면에서 최근 기록을 보는 데 쓴다. */
    @Query("SELECT * FROM event ORDER BY occurredAt DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<EventEntity>

    @Query("SELECT * FROM event WHERE syncStatus = :status ORDER BY occurredAt ASC LIMIT :limit")
    suspend fun batchByStatus(status: SyncStatus, limit: Int): List<EventEntity>

    @Query("SELECT * FROM event WHERE eventId IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<EventEntity>

    @Query("UPDATE event SET syncStatus = :status WHERE eventId IN (:ids)")
    suspend fun updateStatus(ids: List<String>, status: SyncStatus)

    @Query("UPDATE event SET syncStatus = :synced, receivedAt = :receivedAt WHERE eventId = :eventId")
    suspend fun markSynced(eventId: String, receivedAt: String?, synced: SyncStatus = SyncStatus.SYNCED)

    @Query("UPDATE event SET syncAttempts = syncAttempts + 1 WHERE eventId IN (:ids)")
    suspend fun incrementAttempts(ids: List<String>)

    @Query("SELECT COUNT(*) FROM event WHERE syncStatus = :status")
    suspend fun count(status: SyncStatus): Int
}

@Dao
interface SessionDao {
    @Upsert
    suspend fun upsert(session: SessionEntity)

    @Query("SELECT * FROM session WHERE sessionId = :sessionId")
    suspend fun find(sessionId: String): SessionEntity?

    /** 상태와 상관없이 가장 최근에 시작한 세션(앱 재시작 후 복구용). */
    @Query("SELECT * FROM session ORDER BY startedAt DESC LIMIT 1")
    suspend fun findLatest(): SessionEntity?

    /** 아직 끝나지 않은 가장 최근 세션(앱 재시작 후 복구용). */
    @Query("SELECT * FROM session WHERE state IN (:openStates) ORDER BY startedAt DESC LIMIT 1")
    suspend fun findLatestOpen(
        openStates: List<SessionState> = listOf(SessionState.ACTIVE, SessionState.PAUSED)
    ): SessionEntity?
}

@Dao
interface PhaseCacheDao {
    @Upsert
    suspend fun upsert(cache: PhaseCacheEntity)

    @Query("SELECT * FROM phase_cache WHERE id = $SINGLE_ROW_ID")
    suspend fun get(): PhaseCacheEntity?

    @Query("SELECT * FROM phase_cache WHERE id = $SINGLE_ROW_ID")
    fun observe(): Flow<PhaseCacheEntity?>

    @Query("DELETE FROM phase_cache")
    suspend fun clear()
}

@Dao
interface SelectedTargetDao {
    @Upsert
    suspend fun upsert(target: SelectedTargetEntity)

    @Query("SELECT * FROM selected_target WHERE id = $SINGLE_ROW_ID")
    suspend fun get(): SelectedTargetEntity?

    @Query("SELECT * FROM selected_target WHERE id = $SINGLE_ROW_ID")
    fun observe(): Flow<SelectedTargetEntity?>

    @Query("DELETE FROM selected_target")
    suspend fun clear()
}
