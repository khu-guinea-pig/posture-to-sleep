package com.example.posturetosleep.ui.session

import android.os.SystemClock
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime

/**
 * 30초 유지 상태. main 계약(`SessionMachine`·data-contract 7.1)은 B가 30초 유지를 판단해 `TargetPostureHeld`를 보내게
 * 되어 있어, 일반 경로는 B의 [HoldTracker]가 계산한다. 개발자 시험은 가짜 A가 계산한다.
 */
sealed interface HoldStatus {
    /** A의 유지 판정 연결 전. 화면에는 숫자 없이 "유지 판정 연결 전". */
    data object NotConnected : HoldStatus
    /** 진행 중. [elapsedMs]는 A가 단조 증가 시계로 잰 연속 유지 시간. */
    data class Progress(val elapsedMs: Long, val requiredMs: Long = REQUIRED_MS) : HoldStatus
    /** 30초 유지 완료(A 신호). B는 GUIDING이면 2단계를 시작하고 명령을 보낸다. */
    data object Completed : HoldStatus

    companion object {
        /** [문서] 목표 자세 30초 유지. main `SessionMachine`의 `TARGET_POSTURE_HOLD_MS`와 같은 값을 쓴다. */
        const val REQUIRED_MS = com.example.posturetosleep.core.TARGET_POSTURE_HOLD_MS
    }
}

/**
 * 개입 화면의 입력·출력 경계(5단계). 일반 경로는 [AppCoreInterventionSource](main `AppCore`), 개발자 시험은 가짜 A.
 *
 * - [state]: main `AppCore.state.value`. null이면 화면·명령·기록을 만들지 않는다.
 * - [dispatch]: main `AppCore.dispatch`. B는 명령만 보내고 세션·이벤트를 직접 만들지 않는다.
 * - `AppState`에 없는 것은 source가 B 쪽에서 채운다: [sessionTarget](이번 세션의 날짜가 붙은 목표 취침 시각),
 *   [hold](30초 유지), [screenOn](화면 켜짐), [postureInput](자세 입력)
 */
interface InterventionSource {
    /** 개발자 시험 흐름이면 true. 화면에 "시험 흐름 · 기록·서버 저장 안 함"을 표시한다. */
    val isTest: Boolean get() = false
    fun state(): AppState?
    fun dispatch(command: AppCommand)
    fun sessionTarget(): ZonedDateTime?
    fun hold(): HoldStatus
    fun screenOn(): Boolean
    fun postureInput(): PostureInput?

    /** 이번 틱의 판정값(20 = 경계, 판정이 없으면 null). 30초 유지를 직접 세는 source가 쓴다. */
    fun onJudgement(equivalentDegrees: Double?, nowMono: Long) = Unit
}

/** 개입 화면이 쓰는 시각. [mono]는 단조 증가 시계(ms), [wall]은 KST 벽시계. 시험은 가짜 시계를 넣는다. */
interface InterventionClock {
    fun mono(): Long
    fun wall(): ZonedDateTime
}

object SystemInterventionClock : InterventionClock {
    override fun mono(): Long = SystemClock.elapsedRealtime()
    override fun wall(): ZonedDateTime = ZonedDateTime.now(SleepWindows.ZONE)
}
