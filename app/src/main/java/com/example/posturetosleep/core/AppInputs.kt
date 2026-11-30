package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.UtcTime
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow

/**
 * AppCore가 상태를 만들 때 읽는 입력. 지오펜스·센서·침대 판정·서버 단계 조회가 이 값을 채우며,
 * 그것들이 준비되기 전에는 가짜 구현으로 대신해 테스트한다.
 */
interface AppInputs {
    val home: StateFlow<HomeState>
    val bed: StateFlow<BedState>
    val gravity: StateFlow<GravityVector?>

    /** 서버 실험 단계(캐시 포함). 조회·캐시가 모두 없으면 null. */
    val phase: StateFlow<ExperimentPhase?>

    /** 개입 시작 조건을 모두 만족했는지. */
    val triggerSatisfied: StateFlow<Boolean>
}

interface AppClock {
    /** 이벤트 `occurred_at`에 쓰는 UTC 시각 문자열([UtcTime] 형식). */
    fun nowUtc(): String

    /** 기기 시각 변경과 무관하게 증가하는 단조 시계(밀리초). 거절 후 대기 같은 지속 시간에 쓴다. */
    fun elapsedMs(): Long
}

object SystemAppClock : AppClock {
    override fun nowUtc(): String = UtcTime.now()
    override fun elapsedMs(): Long = android.os.SystemClock.elapsedRealtime()
}

fun interface IdGenerator {
    fun newId(): String
}

object UuidIdGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}
