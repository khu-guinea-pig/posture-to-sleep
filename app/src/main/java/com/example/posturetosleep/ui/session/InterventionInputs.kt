package com.example.posturetosleep.ui.session

import android.os.SystemClock
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime

/**
 * 개입 화면의 입력·출력 경계(5단계). 일반 경로는 [AppCoreInterventionSource](main `AppCore`), 개발자 시험은 가짜 A.
 *
 * - [state]: main `AppCore.state.value`. null이면 화면·명령·기록을 만들지 않는다.
 * - [dispatch]: main `AppCore.dispatch`. B는 명령만 보내고 세션·이벤트를 직접 만들지 않는다.
 * - `AppState`에 없는 것은 source가 B 쪽에서 채운다: [sessionTarget](이번 세션의 날짜가 붙은 목표 취침 시각),
 *   [screenOn](화면 켜짐), [postureInput](자세 입력)
 */
interface InterventionSource {
    /** 개발자 시험 흐름이면 true. 화면에 "시험 흐름 · 기록·서버 저장 안 함"을 표시한다. */
    val isTest: Boolean get() = false
    fun state(): AppState?
    fun dispatch(command: AppCommand)
    fun sessionTarget(): ZonedDateTime?
    fun screenOn(): Boolean
    fun postureInput(): PostureInput?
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
