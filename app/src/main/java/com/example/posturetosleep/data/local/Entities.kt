package com.example.posturetosleep.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.CollectionPhase

// 시각 컬럼은 모두 UtcTime 형식의 UTC 문자열이다. 집 좌표·GPS·집 안/밖 상태는 이 DB에 두지 않는다
// (설정과 집 좌표는 DataStore, 업로드 DTO에는 절대 포함하지 않는다).

/** 1초 간격 센서 샘플. 서버 `sensor_samples`에 대응한다. */
@Entity(
    tableName = "sensor_sample",
    indices = [Index(value = ["syncStatus", "occurredAt"])]
)
data class SensorSampleEntity(
    @PrimaryKey val sampleId: String,
    val participantId: String,
    val sessionId: String?,
    val occurredAt: String,
    /** 화면 내용 축 중력(m/s², [com.example.posturetosleep.core.ContentAxes]). [displayRotation]이 null이면 기기 축 원시 값. */
    val gravityX: Double,
    val gravityY: Double,
    val gravityZ: Double,
    val illuminanceLux: Double?,
    val collectionPhase: CollectionPhase,
    val bedState: BedState,
    /** 샘플을 만들 때의 화면 회전(Surface.ROTATION_* 0~3). 읽지 못했으면 null이고, 그때 중력은 보정하지 않았다. */
    val displayRotation: Int? = null,
    val schemaVersion: Int = 1,
    val syncStatus: SyncStatus = SyncStatus.PENDING,
    /** 서버가 최초 적재 시 부여한 시각. 응답으로 받은 값을 저장한다. */
    val receivedAt: String? = null,
    val syncAttempts: Int = 0
)

/** 세션·개입 이벤트. 서버 `intervention_events`에 대응한다. */
@Entity(
    tableName = "event",
    indices = [Index(value = ["syncStatus", "occurredAt"])]
)
data class EventEntity(
    @PrimaryKey val eventId: String,
    val participantId: String,
    val sessionId: String?,
    val eventType: EventType,
    val occurredAt: String,
    /** 이벤트별 payload(JSON 객체 문자열). 카탈로그에 정의된 키만 넣는다. */
    val payloadJson: String = "{}",
    val schemaVersion: Int = 1,
    val syncStatus: SyncStatus = SyncStatus.PENDING,
    val receivedAt: String? = null,
    val syncAttempts: Int = 0
)

/** 앱 재시작 후 세션 복구용 최소 정보. 타이머 복구용 컬럼은 세션 구현 때 마이그레이션으로 추가한다. */
@Entity(tableName = "session")
data class SessionEntity(
    @PrimaryKey val sessionId: String,
    val participantId: String,
    val state: SessionState,
    val interventionStage: InterventionStage,
    val startedAt: String,
    val endedAt: String? = null,
    val endReason: SessionEndReason? = null
)

/** 서버 실험 단계의 로컬 캐시(1행). 오프라인 개입 허용 여부 판단에 쓴다. */
@Entity(tableName = "phase_cache")
data class PhaseCacheEntity(
    @PrimaryKey val id: Int = SINGLE_ROW_ID,
    val participantId: String,
    val phase: ExperimentPhase,
    val phaseUpdatedAt: String?,
    val analysisRetryCount: Int,
    val analysisLastError: String?,
    val analysisLastAttemptAt: String?,
    val cachedAt: String
)

/** 확정된 목표 자세(1행). 오프라인에서도 화면 액션이 쓸 수 있게 후보 ID와 X/Y/Z를 보관한다. */
@Entity(tableName = "selected_target")
data class SelectedTargetEntity(
    @PrimaryKey val id: Int = SINGLE_ROW_ID,
    val participantId: String,
    val candidateId: String,
    val gravityX: Double,
    val gravityY: Double,
    val gravityZ: Double,
    /** 참여자가 직접 선택했으면 true, 선택하지 않아 기본 후보를 쓰면 false. */
    val isExplicit: Boolean,
    val savedAt: String
)

const val SINGLE_ROW_ID = 1
