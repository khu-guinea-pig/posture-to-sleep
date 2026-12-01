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
 * 3. 측정 기간(시작 ~ 시작 + 7일) 안에 기록된 `MEASURING` 샘플 중 전송 대기(`PENDING`)가 없다. 기간이 끝난 뒤에
 *    쌓인 샘플은 보지 않는다. 샘플이 0개여도 충족으로 본다(서버가 `NO_SAMPLES`로 처리하므로 참여자가
 *    `MEASURING`에 영영 갇히지 않게 하려는 선택).
 * 4. 같은 종류의 이벤트가 로컬에 아직 없다(전송 상태 무관, 정확히 한 번).
 *
 * 충돌(`CONFLICT`) 샘플은 막지 않는다. 충돌은 같은 UUID의 행이 서버에 이미 있다는 뜻이라 분석은 서버 행으로
 * 진행할 수 있고, 충돌은 다시 보내지 않아 풀리지 않으므로 막으면 참여자가 `MEASURING`에 영영 갇힌다.
 * 충돌 자체는 업로드할 때 로그로 남는다([SyncEngine]).
 */
object MeasurementCompletion {
    val MEASUREMENT_PERIOD: Duration = Duration.ofDays(7)

    enum class Decision { CREATE, NO_START_TIME, TOO_EARLY, PENDING_REMAINS, ALREADY_CREATED }

    data class Input(
        val measurementStartedAt: Instant?,
        val now: Instant,
        val measuringPending: Int,
        val alreadyCreated: Boolean
    )

    fun decide(input: Input): Decision {
        val started = input.measurementStartedAt ?: return Decision.NO_START_TIME
        return when {
            input.alreadyCreated -> Decision.ALREADY_CREATED
            input.now.isBefore(endOf(started)) -> Decision.TOO_EARLY
            input.measuringPending > 0 -> Decision.PENDING_REMAINS
            else -> Decision.CREATE
        }
    }

    /** `measurement_ended_at`로 쓰는 측정 종료 시각. */
    fun endOf(startedAt: Instant): Instant = startedAt.plus(MEASUREMENT_PERIOD)
}
