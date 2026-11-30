package com.example.posturetosleep.ui.settings

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 목표 취침·기상 시각 입력 모델(B 로컬). 순수 로직.
 *
 * - [문서 US-01] 공통 목표 취침 시각과 기상 시각은 필수이며 기본값이 없다. 자정을 넘어도 하나의 구간이다.
 * - [계약] 서버(`participants.target_bedtime`, `wake_time`)와 `ExperimentApi.registerParticipant`는
 *   공통 시각 한 쌍만 받는다. 요일별 값은 서버에 보내지 않는다.
 * - [B 제안·합의 필요] 요일별 목표 취침 시각 재정의(선택). 요일은 "그날 밤" 기준이다.
 *   00:00~11:59 취침 시각은 자동으로 다음 날 새벽으로 계산한다([isNextDay]).
 *   예: 금요일 02:00 → 토요일 새벽 2시, 토요일 23:00 → 토요일 밤 11시(서로 다른 밤이라 충돌 없음).
 *   비어 있으면 공통 시각을 쓴다. 기상 시각은 공통 하나만 쓴다.
 */
data class BedtimeSettings(
    val commonBedtime: LocalTime? = null,
    val wakeTime: LocalTime? = null,
    val weekdayBedtimes: Map<DayOfWeek, LocalTime> = emptyMap()
) {
    /** 필수 입력이 모두 있고 유효하면 true. 온보딩 완료 조건. */
    val isComplete: Boolean get() = validate().isEmpty()

    /** 입력 오류 목록(빈 목록이면 유효). */
    fun validate(): List<String> = buildList {
        if (commonBedtime == null) add("목표 취침 시각을 입력해 주세요.")
        if (wakeTime == null) add("기상 시각을 입력해 주세요.")
        val wake = wakeTime ?: return@buildList
        // [B 제안] 취침과 기상이 같으면 구간 길이가 0이 되어 판정할 수 없다.
        commonBedtime?.let { checkAgainstWake("공통", it, wake) }
        for ((day, time) in weekdayBedtimes) checkAgainstWake(koreanDay(day), time, wake)
    }

    /** [B 제안] 다음 날 새벽 취침 시각이 기상 시각과 같거나 늦으면(일어난 뒤에 자는 셈) 거부한다. */
    private fun MutableList<String>.checkAgainstWake(name: String, bedtime: LocalTime, wake: LocalTime) {
        if (bedtime == wake) add("$name 목표 취침 시각이 기상 시각과 같을 수 없어요.")
        else if (isNextDay(bedtime) && wake < NIGHT_CUTOFF && bedtime > wake) {
            add("$name 목표 취침 시각(다음 날 ${format(bedtime)})이 기상 시각(${format(wake)})보다 늦어요.")
        }
    }

    /** [day] 밤에 적용할 목표 취침 시각. 요일 값이 없으면 공통 시각. */
    fun bedtimeFor(day: DayOfWeek): LocalTime? = weekdayBedtimes[day] ?: commonBedtime

    fun withWeekday(day: DayOfWeek, time: LocalTime?): BedtimeSettings =
        copy(weekdayBedtimes = if (time == null) weekdayBedtimes - day else weekdayBedtimes + (day to time))

    companion object {
        private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        /** 이 시각보다 이른 취침 시각(00:00~11:59)은 다음 날 새벽으로 본다. */
        val NIGHT_CUTOFF: LocalTime = LocalTime.NOON

        /** 그날 밤 기준으로 다음 날(자정 이후)인지. */
        fun isNextDay(bedtime: LocalTime): Boolean = bedtime < NIGHT_CUTOFF

        /** 화면 표시: "02:00 (다음 날)" / "23:00". */
        fun formatBedtime(bedtime: LocalTime): String =
            format(bedtime) + if (isNextDay(bedtime)) " (다음 날)" else ""

        /**
         * `registerParticipant(targetBedtime, wakeTime)`에 넘기는 문자열.
         * [C와 합의 필요] 형식이 문서에 정해지지 않았다. SQL `time`이 받는 "HH:mm"을 쓴다.
         */
        fun format(time: LocalTime): String = time.format(HHMM)

        /** "HH:mm" 또는 "H:mm"을 읽는다. 잘못된 값이면 null. */
        fun parse(text: String): LocalTime? {
            val t = text.trim()
            if (t.isEmpty()) return null
            return try {
                LocalTime.parse(if (t.length == 4 && t[1] == ':') "0$t" else t, HHMM)
            } catch (e: DateTimeParseException) {
                null
            }
        }

        fun koreanDay(day: DayOfWeek): String = when (day) {
            DayOfWeek.MONDAY -> "월요일"
            DayOfWeek.TUESDAY -> "화요일"
            DayOfWeek.WEDNESDAY -> "수요일"
            DayOfWeek.THURSDAY -> "목요일"
            DayOfWeek.FRIDAY -> "금요일"
            DayOfWeek.SATURDAY -> "토요일"
            DayOfWeek.SUNDAY -> "일요일"
        }
    }
}

/**
 * 설정 저장 경계. 일반 경로는 [LocalSettingsBedtimeStore](main `LocalSettings`의 공통 시각 한 쌍).
 * 공통 시각은 등록 시 `ExperimentApi.registerParticipant`로 서버에도 보낸다. 요일별 값은 main 계약에 없어 저장하지 않는다.
 */
interface BedtimeSettingsStore {
    fun load(): BedtimeSettings
    fun save(settings: BedtimeSettings)
}

