package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 점진적 화면 가림(2단계)의 진행 시간. Android에 의존하지 않는다.
 *
 * 30초 유지가 완료되어 2단계에 들어간 시각부터 이번 취침 구간의 날짜가 붙은 목표 취침 시각까지,
 * 가려진 면적 비율이 0 → 1로 선형으로 늘어난다. 목표 이후에는 최대 진행률(1)을 유지한다.
 * 예: 목표 00:10, 유지 완료 23:50 → 20분 동안 진행, 00:00 무렵 50%, 00:10에 100%.
 *
 * - 남은 시간이 양수면 5분 미만이어도 그 시간을 그대로 쓴다(이전 시험값 "최소 5분"은 없앴다).
 * - 목표 시각이 이미 지났으면 0을 돌려준다 → 2단계에 들어가는 즉시 최대 가림.
 * - 남은 시간은 유지 완료 시점에 벽시계로 한 번만 계산하고, 이후 경과는 단조 증가 시계로 잰다
 *   ([InterventionEffectController]). 기기 시각이 바뀌어도 진행이 튀지 않는다.
 */
object ObscureSchedule {
    /** [팀 결정] 참여자는 모두 KST로 가정한다. */
    val ZONE: ZoneId get() = SleepWindows.ZONE

    /**
     * 2단계 진입 시각 [holdCompletedAt]부터 날짜가 붙은 목표 취침 시각 [target]까지의 진행 시간(ms).
     * 목표가 지났거나 같으면 0(즉시 최대).
     */
    fun durationMs(holdCompletedAt: ZonedDateTime, target: ZonedDateTime): Long {
        val remaining = Duration.between(holdCompletedAt, target)
        return if (remaining.isNegative || remaining.isZero) 0L else remaining.toMillis()
    }
}
