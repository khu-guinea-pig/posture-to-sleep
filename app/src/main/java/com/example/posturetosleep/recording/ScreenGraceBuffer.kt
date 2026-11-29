package com.example.posturetosleep.recording

/** 화면이 꺼진 뒤 샘플을 보류하는 시간(밀리초). 알림을 보려고 화면을 잠깐 껐다 켜는 경우를 위한 유예다. */
const val SCREEN_OFF_GRACE_MS = 30_000L

/**
 * 화면이 꺼진 구간의 샘플을 바로 저장하지 않고 보류했다가 결정하는 버퍼.
 *
 * - 화면이 켜져 있고 저장해도 되는 상태면 샘플을 바로 내보낸다.
 * - 화면이 꺼지면 샘플을 보류한다. 유예 시간 안에 화면이 다시 켜지면 보류한 샘플까지 한꺼번에 내보내고,
 *   유예 시간이 지나도 꺼져 있으면 보류한 샘플을 버린다(폰을 쓰는 자세가 아니므로).
 * - 저장해도 되는 상태가 아니게 되면(집 밖, 취침 구간 밖 등) 보류한 샘플도 버린다.
 *
 * 화면이 꺼진 동안의 샘플이 저장되면 폰을 내려놓은 뒤의 자세가 각 밤의 마지막 샘플이 되어 입면 자세가
 * 오염되기 때문에, 유예 동안 저장하지 않고 보류하는 방식으로 정했다. Android에 의존하지 않는 순수 로직이다.
 */
class ScreenGraceBuffer<T>(private val graceMs: Long = SCREEN_OFF_GRACE_MS) {
    private val held = ArrayDeque<T>()
    private var screenOffSinceMs: Long? = null

    val heldCount: Int get() = held.size

    /**
     * 한 틱의 입력을 받아 지금 저장할 항목들을 돌려준다.
     *
     * @param item 이번 틱의 샘플. 센서 값이 없어서 만들 수 없으면 null
     * @param allowed 화면을 제외한 저장 조건(취침 구간, 집 안 등)을 만족하는지
     * @param screenOn 화면이 켜져 있는지
     * @param nowMs 단조 증가 시계(ms)
     */
    fun onTick(item: T?, allowed: Boolean, screenOn: Boolean, nowMs: Long): List<T> {
        if (screenOn) {
            screenOffSinceMs = null
        } else if (screenOffSinceMs == null) {
            screenOffSinceMs = nowMs
        }

        if (!allowed) {
            held.clear()
            return emptyList()
        }
        if (screenOn) {
            val out = held.toList() + listOfNotNull(item)
            held.clear()
            return out
        }

        val offSince = screenOffSinceMs ?: nowMs
        if (nowMs - offSince >= graceMs) {
            held.clear() // 유예가 지났다. 폰 사용이 끝난 것으로 보고 버린다.
        } else if (item != null) {
            held.addLast(item)
        }
        return emptyList()
    }
}
