package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.ui.session.InterventionDriver
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [개발자 시험 전용] 개입 흐름 시험의 상태 묶음(7단계 3차). 화면 회전 동안 `RetainedUiState.devState`로 넘긴다.
 *
 * **View·Activity·Context·Handler·Runnable·SensorEventListener·Filament 객체를 넣지 않는다.**
 * 화면([DevInterventionScreen])은 매번 새로 만들고 이 값으로 다시 그린다. 센서는 [sensorOn] 표시만 보존하고 새 화면이
 * 필요할 때 한 번 다시 켠다. 시험 경로에서 빠지면 버려지고, 다시 들어오면 새 시험이 된다.
 *
 * - 가짜 A의 기록은 화면이 아니라 이 묶음의 [logLines]에 쌓인다([record]). 화면은 [logVersion]이 바뀌면 다시 그린다
 *   (화면 쪽 콜백을 들고 있지 않아 이전 화면을 붙잡지 않는다).
 * - [driver]를 그대로 다시 쓰므로 회전 뒤에도 단계·가림 시작 시각·머리 방향이 이어지고 명령을 다시 보내지 않는다.
 * - 가짜 시계는 화면의 틱에서만 앞으로 간다 → 화면이 분리된 동안(회전 중)에는 멈췄다가 다시 붙으면 이어 간다
 *   (개발자 시험의 알려진 동작). 실제 시계·A 상태와 무관하다.
 */
class DevInterventionState(start: ZonedDateTime) {
    val clock = DevClock(start)
    val logLines = ArrayDeque<String>()
    /** [logLines]가 바뀔 때마다 1씩 증가. */
    var logVersion = 0
        private set
    val core = DevInterventionCore(clock) { record(it) }
    val candidates = DevInterventionCandidates()
    /** 12-01: 허용 각도 분석용 자세 기록(화면 회전 뒤에도 이어서 기록). */
    val recorder = DevPostureRecorder()
    /** [12-01 시험] 가상 자동 회전으로 판정할지(개발자 시험에서만). */
    var virtualRotation = false
    val driver = InterventionDriver(core).apply { candidates = this@DevInterventionState.candidates.loadNow() }

    // 화면 설정(회전 뒤 같은 모습으로)
    var realtime = true
    var sliderProgress = 50
    var sensorOn = false
    var toolsOpen = true
    var screenCollapsed = false

    /**
     * 12-01: 앞에 실제 시각(초 이하 포함)을 붙인다. 가짜 시계는 멈추거나 앞당길 수 있어서 그것만으로는
     * 같은 초에 여러 번 바뀐 것처럼 보였다. 괄호 안은 시험 시각(가짜 시계).
     */
    fun record(line: String) {
        logLines.addFirst("${java.time.LocalTime.now().format(REAL)} (시험 ${clock.wall().format(HM)})  $line")
        while (logLines.size > MAX_LOG) logLines.removeLast()
        logVersion++
    }

    companion object {
        const val MAX_LOG = 40
        private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.KOREAN)
        private val REAL: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.S", Locale.KOREAN)

        /** 수면 일정의 이번(또는 다음) 취침 판단 시작 5분 전부터. 일정이 없으면 [now]. */
        fun startTime(settings: BedtimeSettings, now: ZonedDateTime = ZonedDateTime.now(SleepWindows.ZONE)): ZonedDateTime {
            val w = SleepWindows.current(settings, now) ?: SleepWindows.next(settings, now)
            return w?.triggerStart?.minusMinutes(5) ?: now
        }
    }
}
