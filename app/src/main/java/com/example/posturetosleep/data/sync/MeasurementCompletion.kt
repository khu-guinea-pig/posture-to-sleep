package com.example.posturetosleep.data.sync

import java.time.Duration
import java.time.Instant

/**
 * `MEASUREMENT_UPLOAD_COMPLETED`를 지금 만들어도 되는지 판정하는 순수 함수. 기준이 너무 빡빡하면 이 파일만
 * 고치면 된다(입력 수집은 [SyncEngine]이, 이 파일은 규칙만 안다).
 *
 * 모두 만족해야 [Decision.CREATE]다.
 * 1. 측정 시작 시각을 안다.
 * 2. 지금이 측정 시작 + [MEASUREMENT_PERIOD] 이후다.
 * 3. 측정 기간(시작 ~ 시작 + 5일) 안에 기록된 `MEASURING` 샘플 중 전송 대기(`PENDING`)가 없다. 기간이 끝난 뒤에
 *    쌓인 샘플은 보지 않는다. 샘플이 0개여도 충족으로 본다(서버가 `NO_SAMPLES`로 처리하므로 참여자가
 *    `MEASURING`에 영영 갇히지 않게 하려는 선택).
 * 4. 같은 범위의 샘플에 충돌(`CONFLICT`)이 없다(충돌이 있으면 측정 데이터가 온전한지 알 수 없다). 이벤트의
 *    충돌은 분석 입력이 아니라서 보지 않는다.
 * 5. 같은 종류의 이벤트가 로컬에 아직 없다(전송 상태 무관, 정확히 한 번).
 */
object MeasurementCompletion {
    val MEASUREMENT_PERIOD: Duration = Duration.ofDays(5)

    enum class Decision { CREATE, NO_START_TIME, TOO_EARLY, PENDING_REMAINS, CONFLICT_EXISTS, ALREADY_CREATED }

    data class Input(
        val measurementStartedAt: Instant?,
        val now: Instant,
        val measuringPending: Int,
        /** 측정 기간 안에 기록된 `MEASURING` 샘플 중 `CONFLICT`의 수. */
        val measuringConflicts: Int,
        val alreadyCreated: Boolean
    )

    fun decide(input: Input): Decision {
        val started = input.measurementStartedAt ?: return Decision.NO_START_TIME
        return when {
            input.alreadyCreated -> Decision.ALREADY_CREATED
            input.now.isBefore(endOf(started)) -> Decision.TOO_EARLY
            input.measuringConflicts > 0 -> Decision.CONFLICT_EXISTS
            input.measuringPending > 0 -> Decision.PENDING_REMAINS
            else -> Decision.CREATE
        }
    }

    /** `measurement_ended_at`로 쓰는 측정 종료 시각. */
    fun endOf(startedAt: Instant): Instant = startedAt.plus(MEASUREMENT_PERIOD)
}
