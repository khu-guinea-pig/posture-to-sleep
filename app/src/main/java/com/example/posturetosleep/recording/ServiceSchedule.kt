package com.example.posturetosleep.recording

import com.example.posturetosleep.core.ExperimentPhase
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 수집 서비스를 켜고 끄는 시각 계산. 서비스는 목표 취침 시각 30분 전([SleepWindow.LEAD_MINUTES])에 켜서
 * 기상 시각에 끈다. 구간 판정은 [SleepWindow]와 같고, 자정을 넘는 구간(예: 22:30 ~ 07:00)도 하나로 본다.
 * 시작은 포함, 종료는 제외한다. 서머타임은 고려하지 않는다.
 *
 * Android에 의존하지 않는 순수 계산이다. 알람 예약은 `sensing.ServiceAlarms`가 이 결과를 쓴다.
 */
object ServiceSchedule {

    /** 서비스가 켜져 있어야 하는 시각인가. */
    fun contains(now: LocalDateTime, bedtime: LocalTime, wakeTime: LocalTime): Boolean =
        SleepWindow.contains(now.toLocalTime(), bedtime, wakeTime)

    /** 다음 시작 시각. 지금이 구간 안이면 지금(즉시 시작)이다. */
    fun nextStart(now: LocalDateTime, bedtime: LocalTime, wakeTime: LocalTime): LocalDateTime =
        if (contains(now, bedtime, wakeTime)) now else nextStartAlarm(now, bedtime)

    /** 다음 종료 시각. 지금 이후(지금 제외)에 처음 오는 기상 시각이다. */
    fun nextEnd(now: LocalDateTime, wakeTime: LocalTime): LocalDateTime = nextOccurrence(now, wakeTime)

    /**
     * 시작 알람을 걸 시각. 지금이 구간 안이어도 즉시 시작과 별개로, 지금 이후(지금 제외)에 처음 오는
     * 구간 시작 시각이다. 구간 안에서 예약하면 다음 날 시작이 된다.
     */
    fun nextStartAlarm(now: LocalDateTime, bedtime: LocalTime): LocalDateTime =
        nextOccurrence(now, bedtime.minusMinutes(SleepWindow.LEAD_MINUTES))

    /** 알람이 서비스를 시작해도 되는 조건: 참여자 ID와 두 시각이 있고 실험 단계가 측정 또는 개입이다. */
    fun canStart(
        participantId: String?,
        bedtime: LocalTime?,
        wakeTime: LocalTime?,
        phase: ExperimentPhase?
    ): Boolean = participantId != null && bedtime != null && wakeTime != null &&
        (phase == ExperimentPhase.MEASURING || phase == ExperimentPhase.INTERVENING)

    private fun nextOccurrence(now: LocalDateTime, time: LocalTime): LocalDateTime {
        val today = now.toLocalDate().atTime(time)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }
}
