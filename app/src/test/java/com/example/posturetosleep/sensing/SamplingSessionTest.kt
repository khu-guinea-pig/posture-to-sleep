package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.BedClassifier
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SamplingSessionTest {

    /** 윈도우가 정확히 10개일 때만 IN_BED를 돌려주는 가짜. 받은 윈도우 크기를 기록한다. */
    private class RecordingClassifier : BedClassifier {
        val sizes = mutableListOf<Int>()
        override fun classify(samples: List<GravityVector>): BedState {
            sizes += samples.size
            return if (samples.size == 10) BedState.IN_BED else BedState.UNKNOWN
        }
    }

    private val g = GravityVector(0.0, 0.0, 9.8)
    private fun fresh(at: Long) = Timed(g, at)

    @Test
    fun windowFillsOneSamplePerTickUpToTen() {
        val classifier = RecordingClassifier()
        val session = SamplingSession(classifier)

        var last: TickResult? = null
        for (i in 0 until 12) last = session.onTick(fresh(i * 1000L), i * 1000L)

        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 10, 10), classifier.sizes)
        assertEquals(BedState.IN_BED, last!!.bed)
        assertEquals(10, session.stats().windowFill)
    }

    @Test
    fun zMeanIsOnlyReportedOnceTheWindowIsFull() {
        val session = SamplingSession(RecordingClassifier())
        var last: TickResult? = null

        for (i in 0 until 9) last = session.onTick(Timed(GravityVector(0.0, 0.0, i.toDouble()), i * 1000L), i * 1000L)
        assertNull(last!!.zMean)

        last = session.onTick(Timed(GravityVector(0.0, 0.0, 9.0), 9_000L), 9_000L)
        assertEquals(4.5, last.zMean!!, 1e-9) // (0+1+...+9) / 10

        // 윈도우가 미끄러지면 가장 오래된 값(0)이 빠지고 10이 들어온다.
        last = session.onTick(Timed(GravityVector(0.0, 0.0, 10.0), 10_000L), 10_000L)
        assertEquals(5.5, last.zMean!!, 1e-9)
    }

    @Test
    fun staleGravityClearsTheWindow() {
        val classifier = RecordingClassifier()
        val session = SamplingSession(classifier)
        for (i in 0 until 10) session.onTick(fresh(i * 1000L), i * 1000L)

        // 마지막 센서 값이 3초 전(기준 2초 초과)이면 이번 틱은 샘플로 쓰지 않는다.
        val result = session.onTick(Timed(g, 9_000L), 12_000L)

        assertEquals(false, result.gravityFresh)
        assertEquals(BedState.UNKNOWN, result.bed)
        assertEquals(0, session.stats().windowFill)
        assertEquals(1L, session.stats().staleTicks)
    }

    @Test
    fun missingGravityIsStale() {
        val session = SamplingSession(RecordingClassifier())

        val result = session.onTick(null, 1_000L)

        assertEquals(false, result.gravityFresh)
        assertEquals(1L, session.stats().staleTicks)
        assertEquals(0L, session.stats().freshTicks)
    }

    @Test
    fun windowRestartsFromEmptyAfterAGap() {
        val classifier = RecordingClassifier()
        val session = SamplingSession(classifier)
        for (i in 0 until 5) session.onTick(fresh(i * 1000L), i * 1000L)
        session.onTick(null, 5_000L)

        session.onTick(fresh(6_000L), 6_000L)

        assertEquals(1, classifier.sizes.last())
    }

    @Test
    fun tracksTickGapsAndTheLargestOne() {
        val session = SamplingSession(RecordingClassifier())

        val first = session.onTick(fresh(0L), 0L)
        val second = session.onTick(fresh(1_000L), 1_000L)
        val third = session.onTick(fresh(4_500L), 4_500L)

        assertNull(first.gapMs)
        assertEquals(1_000L, second.gapMs)
        assertEquals(3_500L, third.gapMs)
        assertEquals(3_500L, session.stats().maxGapMs)
        assertEquals(3L, session.stats().ticks)
        assertEquals(3L, session.stats().freshTicks)
    }
}
