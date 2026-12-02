package com.example.posturetosleep.data.local

/** 서버 전송 상태. `CONFLICT`는 같은 UUID에 다른 내용이 이미 있는 경우로, 로컬 원본을 보존한다. */
enum class SyncStatus { PENDING, SYNCED, CONFLICT }

/** 세션 종료 이유. `SESSION_ENDED` 이벤트의 `end_reason`과 같은 값이다. */
enum class SessionEndReason { SCREEN_OFF_30_MIN, CANCELLED_TODAY }

/** `docs/data-contract.md` 5절 이벤트 카탈로그의 `event_type` 18종. */
enum class EventType {
    SESSION_STARTED,
    CONFIRMATION_SHOWN,
    CONFIRMATION_RESPONDED,
    INTERVENTION_STARTED,
    TARGET_POSTURE_HELD,
    INTERVENTION_STAGE_CHANGED,
    INTERVENTION_PAUSED,
    INTERVENTION_RESUMED,
    INTERVENTION_CANCELLED_TODAY,
    SESSION_ENDED,
    POSTURE_SELECTED,
    SENSOR_UNAVAILABLE,
    MEASUREMENT_UPLOAD_COMPLETED,
    SCREEN_TURNED_ON,
    SCREEN_TURNED_OFF,
    TIMING_INTERRUPTED,
    UPLOAD_FAILED,
    SCHEDULE_CHANGED
}
