package com.example.posturetosleep.ui.intervention

import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 점진적 화면 가림의 진행 시간. Android에 의존하지 않는다.
 *
 * [B 제안] 30초 유지가 완료된 시각부터 목표 취침 시각까지 가려지는 면적이 시간에 선형으로 늘어난다.
 * 예: 목표 20분 전에 유지가 완료되면 20분에 걸쳐 0% → 100%.
 *
 * 남은 시간은 유지 완료 시점에 벽시계로 한 번만 계산하고, 이후 진행은 단조 증가 시계로 잰다
 * (기기 시각이 바뀌어도 진행이 튀지 않게 하기 위해서다).
 */
object ObscureSchedule {
    /** [팀 결정] 참여자는 모두 KST로 가정한다. */
    val ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    /** [문서] 트리거는 목표 취침 시각 30분 전부터 열린다. */
    val TRIGGER_LEAD: Duration = Duration.ofMinutes(30)

    /**
     * [시험값·팀 결정 필요] 남은 시간이 이보다 짧거나 목표 시각이 이미 지났을 때 쓰는 최소 진행 시간.
     * (트리거 창은 기상 시각까지 열려 있으므로 목표 시각 이후에도 유지 완료가 일어날 수 있다.)
     */
    val MIN_DURATION: Duration = Duration.ofMinutes(5)

    /**
     * 유지 완료 시각 [now]에서 목표 취침 시각 [targetBedtime]까지의 가림 진행 시간(ms).
     *
     * - 다음에 오는 목표 시각이 트리거 창(30분) 안이면 그때까지 남은 시간을 쓴다. 자정을 넘는 경우도 포함한다.
     * - 그보다 멀면 목표 시각이 이미 지난 것이므로 [minDuration]을 쓴다.
     * - 남은 시간이 [minDuration]보다 짧아도 [minDuration]을 쓴다.
     */
    fun durationMs(
        now: ZonedDateTime,
        targetBedtime: LocalTime,
        minDuration: Duration = MIN_DURATION
    ): Long {
        val local = now.withZoneSameInstant(ZONE)
        var next = local.with(targetBedtime).withNano(0)
        if (next.isBefore(local)) next = next.plusDays(1)
        val remaining = Duration.between(local, next)
        val chosen = if (remaining > TRIGGER_LEAD) minDuration else maxOf(remaining, minDuration)
        return chosen.toMillis()
    }
}
