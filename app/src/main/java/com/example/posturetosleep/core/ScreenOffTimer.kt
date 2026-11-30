package com.example.posturetosleep.core

/** 개입 중 화면이 이만큼 연속으로 꺼져 있으면 세션을 종료한다. */
internal const val SCREEN_OFF_TIMEOUT_MS = 30 * 60 * 1000L

/**
 * 화면이 끊기지 않고 꺼져 있던 시간을 재서 30분 종료 시점을 판정한다(`docs/requirements.md` US-06·US-07).
 * Android에 의존하지 않으며, 시간은 호출하는 쪽이 단조 증가 시계 값으로 넘긴다.
 *
 * - 세션이 `ACTIVE`가 아니면(일시정지 포함) 재던 시간을 버린다. 그래서 재개하면 0부터 다시 잰다.
 * - 화면이 켜지면 0으로 되돌린다.
 * - 한도에 도달하면 그 뒤 틱에서도 계속 true를 돌려준다. 종료 처리가 실패해도 다음 틱에 다시 시도하게 하려는
 *   것이며, 종료되어 `ACTIVE`가 아니게 되면 자연히 멈춘다.
 */
internal class ScreenOffTimer(private val timeoutMs: Long = SCREEN_OFF_TIMEOUT_MS) {
    private var offSinceMs: Long? = null

    /** @return 화면이 [timeoutMs] 이상 연속으로 꺼져 있었으면 true */
    fun onTick(nowMs: Long, screenOn: Boolean, active: Boolean): Boolean {
        if (!active || screenOn) {
            offSinceMs = null
            return false
        }
        val since = offSinceMs ?: nowMs.also { offSinceMs = it }
        return nowMs - since >= timeoutMs
    }
}
