package com.example.posturetosleep.recording

import java.time.LocalTime

/**
 * 샘플과 화면 이벤트를 저장하는 시간대: 목표 취침 시각 30분 전부터 기상 시각까지.
 * 자정을 넘는 구간도 하나의 구간으로 본다(예: 22:30 ~ 07:00). 트리거 평가의 시간 조건과 같다.
 */
object SleepWindow {
    const val LEAD_MINUTES = 30L

    fun contains(now: LocalTime, bedtime: LocalTime, wakeTime: LocalTime): Boolean {
        val start = bedtime.minusMinutes(LEAD_MINUTES)
        return if (start.isBefore(wakeTime)) {
            // 자정을 넘지 않는 구간(예: 00:30 ~ 09:00)
            !now.isBefore(start) && now.isBefore(wakeTime)
        } else {
            // 자정을 넘는 구간(예: 23:00 ~ 07:00)
            !now.isBefore(start) || now.isBefore(wakeTime)
        }
    }
}
