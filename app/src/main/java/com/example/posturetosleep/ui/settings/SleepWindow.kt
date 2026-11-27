package com.example.posturetosleep.ui.settings

import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 하나의 취침 구간. 날짜가 붙은 목표 취침 시각과 기상 시각을 쓴다(KST).
 *
 * - [night] = 이 구간이 속한 밤(요일별 값을 고르는 날짜)
 * - [triggerStart] = 목표 취침 시각 − 30분: [문서 US-02] 트리거를 평가할 수 있는 가장 이른 시점
 * - [wake] = 목표 취침 시각 다음에 처음 오는 기상 시각(자정을 넘을 수 있음): 트리거 평가가 끝나는 시점
 *
 * 요일은 "그날 밤" 기준이고 00:00~11:59 취침 시각은 다음 날 새벽이다([BedtimeSettings.isNextDay]).
 * 예: 월요일 밤 목표 00:10, 기상 07:00 → triggerStart 월 23:40, target 화 00:10, wake 화 07:00.
 * 목표 시각이 지난 뒤에도 같은 구간 안에서는 화요일 00:10을 기준으로 삼는다.
 */
data class SleepWindow(
    val target: ZonedDateTime,
    val wake: ZonedDateTime,
    /** 이 구간이 속한 밤의 날짜(그날 저녁). */
    val night: java.time.LocalDate = target.toLocalDate(),
    /** 요일별 재정의 값으로 만든 구간이면 true, 공통 시각이면 false. */
    val fromWeekdayOverride: Boolean = false
) {
    val triggerStart: ZonedDateTime get() = target.minus(SleepWindows.TRIGGER_LEAD)

    /** [now]가 트리거 평가 구간 [triggerStart, wake) 안인지. */
    fun contains(now: ZonedDateTime): Boolean = !now.isBefore(triggerStart) && now.isBefore(wake)
}

object SleepWindows {
    /** [팀 결정] 참여자는 모두 KST로 가정한다. */
    val ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    /** [문서] 트리거는 목표 취침 시각 30분 전부터 열린다. */
    val TRIGGER_LEAD: Duration = Duration.ofMinutes(30)

    /**
     * [now]가 속한 취침 구간. 어느 구간에도 속하지 않으면 null.
     * A의 트리거 평가는 설정을 평가할 때마다 이 함수를 다시 불러 최신 설정을 쓴다(US-01: 다음 평가부터 반영).
     * 밤 기준이라 서로 다른 밤의 구간은 보통 겹치지 않는다. 극단적인 값으로 겹치면
     * [B 제안] 사용자가 직접 정한 요일 값을 우선하고, 그다음 목표 시각이 이른 구간을 쓴다.
     */
    fun current(settings: BedtimeSettings, now: ZonedDateTime): SleepWindow? {
        val local = now.withZoneSameInstant(ZONE)
        return candidates(settings, local).filter { it.contains(local) }
            .sortedWith(compareByDescending<SleepWindow> { it.fromWeekdayOverride }.thenBy { it.target })
            .firstOrNull()
    }

    /** [now] 이후(또는 지금) 처음 열리는 구간. 화면에 "다음 목표 시각"을 보여 줄 때 쓴다. */
    fun next(settings: BedtimeSettings, now: ZonedDateTime): SleepWindow? {
        val local = now.withZoneSameInstant(ZONE)
        current(settings, local)?.let { return it }
        return candidates(settings, local).filter { it.triggerStart.isAfter(local) }.minByOrNull { it.triggerStart }
    }

    /** 그저께~내일 밤의 목표 시각으로 만든 구간 후보. */
    private fun candidates(settings: BedtimeSettings, local: ZonedDateTime): List<SleepWindow> {
        val wakeTime = settings.wakeTime ?: return emptyList()
        return (-2L..1L).mapNotNull { offset ->
            val night = local.toLocalDate().plusDays(offset)
            val bedtime = settings.bedtimeFor(night.dayOfWeek) ?: return@mapNotNull null
            val date = if (BedtimeSettings.isNextDay(bedtime)) night.plusDays(1) else night
            val target = date.atTime(bedtime).atZone(ZONE)
            var wake = date.atTime(wakeTime).atZone(ZONE)
            if (!wake.isAfter(target)) wake = wake.plusDays(1)
            SleepWindow(target, wake, night, fromWeekdayOverride = settings.weekdayBedtimes.containsKey(night.dayOfWeek))
        }
    }
}
