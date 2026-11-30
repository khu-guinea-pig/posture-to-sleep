package com.example.posturetosleep.recording

import com.example.posturetosleep.data.local.EventType

/**
 * 틱마다 화면 상태를 받아 켜짐·꺼짐이 바뀐 순간을 알려 준다. 처음 받은 상태는 변화가 아니므로 이벤트를
 * 만들지 않는다.
 */
class ScreenEventDetector {
    private var last: Boolean? = null

    fun onTick(screenOn: Boolean): EventType? {
        val previous = last
        last = screenOn
        return when {
            previous == null || previous == screenOn -> null
            screenOn -> EventType.SCREEN_TURNED_ON
            else -> EventType.SCREEN_TURNED_OFF
        }
    }
}
