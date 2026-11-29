package com.example.posturetosleep.data.local

import androidx.room.withTransaction
import com.example.posturetosleep.core.CoreStore
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.TargetPosture
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [CoreStore]의 Room 구현. 전이 하나에 속한 쓰기는 한 트랜잭션으로 묶는다. */
class RoomCoreStore(private val db: AppDatabase) : CoreStore {

    override val selectedTarget: Flow<TargetPosture?> =
        db.selectedTargetDao().observe().map { it?.toTarget() }

    override suspend fun currentSelectedTarget(): TargetPosture? =
        db.selectedTargetDao().get()?.toTarget()

    override suspend fun loadOpenSession(): SessionEntity? = db.sessionDao().findLatestOpen()

    override suspend fun saveTransition(session: SessionEntity?, events: List<EventEntity>) {
        db.withTransaction {
            if (session != null) db.sessionDao().upsert(session)
            events.forEach { db.eventDao().insert(it) }
        }
    }

    override suspend fun saveSelectedTarget(
        participantId: String,
        target: TargetPosture,
        savedAt: String,
        event: EventEntity?
    ) {
        db.withTransaction {
            db.selectedTargetDao().upsert(
                SelectedTargetEntity(
                    participantId = participantId,
                    candidateId = target.candidateId,
                    gravityX = target.gravity.x,
                    gravityY = target.gravity.y,
                    gravityZ = target.gravity.z,
                    isExplicit = target.isExplicit,
                    savedAt = savedAt
                )
            )
            if (event != null) db.eventDao().insert(event)
        }
    }

    private fun SelectedTargetEntity.toTarget() = TargetPosture(
        candidateId = candidateId,
        gravity = GravityVector(gravityX, gravityY, gravityZ),
        isExplicit = isExplicit
    )
}
