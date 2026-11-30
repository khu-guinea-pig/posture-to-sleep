package com.example.posturetosleep.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenGraceBufferTest {
    private val grace = 30_000L
    private fun buffer() = ScreenGraceBuffer<Int>(grace)

    @Test
    fun savesImmediatelyWhileTheScreenIsOnAndAllowed() {
        val b = buffer()

        assertEquals(listOf(1), b.onTick(1, allowed = true, screenOn = true, nowMs = 0))
        assertEquals(listOf(2), b.onTick(2, allowed = true, screenOn = true, nowMs = 1_000))
    }

    @Test
    fun holdsSamplesWhileTheScreenIsOff() {
        val b = buffer()

        assertEquals(emptyList<Int>(), b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000))
        assertEquals(emptyList<Int>(), b.onTick(2, allowed = true, screenOn = false, nowMs = 2_000))
        assertEquals(2, b.heldCount)
    }

    @Test
    fun flushesHeldSamplesWhenTheScreenComesBackWithinTheGrace() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000)
        b.onTick(2, allowed = true, screenOn = false, nowMs = 2_000)

        val out = b.onTick(3, allowed = true, screenOn = true, nowMs = 3_000)

        assertEquals(listOf(1, 2, 3), out)
        assertEquals(0, b.heldCount)
    }

    @Test
    fun discardsHeldSamplesOnceTheGraceHasPassed() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000) // 꺼진 시각 1초
        b.onTick(2, allowed = true, screenOn = false, nowMs = 30_999)
        assertEquals(2, b.heldCount) // 29.999초 지남: 아직 유예 안

        b.onTick(3, allowed = true, screenOn = false, nowMs = 31_000) // 정확히 30초 지남

        assertEquals(0, b.heldCount)
        assertEquals(emptyList<Int>(), b.onTick(4, allowed = true, screenOn = false, nowMs = 40_000))
        assertEquals(0, b.heldCount) // 유예가 끝난 뒤에는 더 보류하지 않는다
    }

    @Test
    fun aScreenThatComesBackAfterTheGraceOnlySavesTheCurrentSample() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000)
        b.onTick(2, allowed = true, screenOn = false, nowMs = 40_000) // 유예 지남, 버림

        val out = b.onTick(3, allowed = true, screenOn = true, nowMs = 41_000)

        assertEquals(listOf(3), out)
    }

    @Test
    fun leavingTheAllowedStateDropsHeldSamples() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000)
        b.onTick(2, allowed = true, screenOn = false, nowMs = 2_000)

        assertEquals(emptyList<Int>(), b.onTick(3, allowed = false, screenOn = false, nowMs = 3_000))
        assertEquals(0, b.heldCount)

        // 조건이 돌아와 화면이 켜져도 앞서 보류했던 샘플은 돌아오지 않는다
        assertEquals(listOf(4), b.onTick(4, allowed = true, screenOn = true, nowMs = 4_000))
    }

    @Test
    fun nothingIsSavedWhenNotAllowed() {
        val b = buffer()

        assertEquals(emptyList<Int>(), b.onTick(1, allowed = false, screenOn = true, nowMs = 0))
    }

    @Test
    fun aMissingSampleStillFlushesWhatWasHeld() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000)

        val out = b.onTick(null, allowed = true, screenOn = true, nowMs = 2_000)

        assertEquals(listOf(1), out)
    }

    @Test
    fun aShortScreenOffRestartsTheGraceNextTime() {
        val b = buffer()
        b.onTick(1, allowed = true, screenOn = false, nowMs = 1_000)
        b.onTick(2, allowed = true, screenOn = true, nowMs = 2_000) // 다시 켜짐, 유예 시계 초기화
        b.onTick(3, allowed = true, screenOn = false, nowMs = 100_000) // 새로 꺼짐

        assertEquals(1, b.heldCount) // 이전 꺼짐 시각(1초)으로 계산하면 이미 유예가 지났을 것이다
    }
}
