package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.SessionEntity
import kotlinx.coroutines.flow.Flow

/**
 * AppCore가 쓰는 로컬 저장 창구. Room 구현은 `RoomCoreStore`이고, 테스트는 메모리 가짜를 쓴다.
 * 한 번의 전이로 생긴 세션과 이벤트는 함께 저장되어야 한다.
 */
interface CoreStore {
    /** 확정된 목표 자세. 오프라인에서 앱을 다시 열어도 마지막 값이 나온다. */
    val selectedTarget: Flow<TargetPosture?>

    suspend fun currentSelectedTarget(): TargetPosture?

    /**
     * 가장 최근 세션(상태 무관). 앱 재시작 후 복구에 쓴다. 진행 중(`ACTIVE`/`PAUSED`)뿐 아니라 당일 취소·종료된
     * 세션도 돌려줘야, 다시 시작해도 그날 안에는 개입이 되살아나지 않는다.
     */
    suspend fun loadLatestSession(): SessionEntity?

    /** 세션(없을 수 있음)과 이벤트를 한 번에 저장한다. */
    suspend fun saveTransition(session: SessionEntity?, events: List<EventEntity>)

    /** 목표 자세와, 직접 선택한 경우의 이벤트를 한 번에 저장한다. */
    suspend fun saveSelectedTarget(
        participantId: String,
        target: TargetPosture,
        savedAt: String,
        event: EventEntity?
    )
}
