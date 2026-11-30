package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Test

/** 11-29: 한 번 올라간 단계는 최소 1초 유지(흑백·3D 안내가 1초도 안 돼 꺼지는 깜빡임 방지). */
class PostureAlertMinHoldTest {
    private val gray = 1.6   // 흑백 경계(1.33) 위
    private val inside = 0.5 // 자세 안

    @Test
    fun grayscaleStaysAtLeastOneSecond() {
        val t = PostureAlertTracker()
        t.update(gray, 0)
        assertEquals(AlertLevel.GRAYSCALE, t.update(gray, 500))   // 0.5초 지연 후 흑백
        assertEquals(AlertLevel.GRAYSCALE, t.update(inside, 700)) // 0.2초 만에 돌아와도 유지
        assertEquals(AlertLevel.GRAYSCALE, t.update(inside, 1_400))
        assertEquals(AlertLevel.NONE, t.update(inside, 1_500))    // 1초 지나면 해제
    }

    @Test
    fun longEnoughStayReleasesImmediately() {
        val t = PostureAlertTracker()
        t.update(gray, 0)
        t.update(gray, 500)
        t.update(gray, 3_000)
        assertEquals(AlertLevel.NONE, t.update(inside, 3_050)) // 이미 1초 넘게 켜져 있었으면 바로 해제
    }

    @Test
    fun zeroMinHoldKeepsOldBehaviour() {
        val t = PostureAlertTracker(AlertConfig(minHoldMs = 0))
        t.update(gray, 0)
        t.update(gray, 500)
        assertEquals(AlertLevel.NONE, t.update(inside, 600))
    }
}
