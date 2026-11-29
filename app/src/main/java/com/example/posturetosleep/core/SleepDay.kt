package com.example.posturetosleep.core

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * "당일"의 기준. 취침 구간 하나(목표 취침 시각 30분 전부터 기상 시각까지,
 * [com.example.posturetosleep.recording.SleepWindow])를 하루로 본다. 당일 취소·종료된 세션은 다음 취침
 * 구간이 시작될 때(취침 30분 전) 비운다.
 *
 * 기상 시각은 필요 없다. 구간 시작 시각만으로 "가장 최근에 시작한 구간"이 정해지기 때문이다.
 */
internal object SleepDay {
    private const val LEAD_MINUTES = 30L

    /** [now] 이전(같은 시각 포함)에 가장 최근에 시작한 취침 구간의 시작 시각. */
    fun currentWindowStart(now: LocalDateTime, bedtime: LocalTime): LocalDateTime {
        val todayStart = now.toLocalDate().atTime(bedtime.minusMinutes(LEAD_MINUTES))
        return if (now.isBefore(todayStart)) todayStart.minusDays(1) else todayStart
    }
}
