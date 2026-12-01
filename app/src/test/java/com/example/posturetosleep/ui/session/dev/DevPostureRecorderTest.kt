package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.core.GravityVector
import java.nio.file.Files
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevPostureRecorderTest {
    private val now = ZonedDateTime.parse("2026-12-01T23:10:00+09:00[Asia/Seoul]")

    private fun row(s: PostureScenario) = PostureRecordRow(
        wall = now, elapsedMs = 1_000, scenario = s, session = "ACTIVE", autoRotate = 1, displayRotation = 1,
        raw = GravityVector(1.0, 2.0, 3.0), content = GravityVector(-2.0, 1.0, 3.0), target = GravityVector(0.0, 0.0, -9.81),
        instantDegrees = 12.3, meanDegrees = 11.0, sideDegrees = 10.0, pitchDegrees = 5.0,
        zone = "WITHIN", status = "JUDGED", samples = 3, outsideDegrees = 15.0, returnDegrees = 10.0, windowMs = 3_000
    )

    @Test fun csvHasSameColumnsAsHeader() {
        val cols = row(PostureScenario.HOLD).csv().split(",")
        assertEquals(PostureRecordRow.HEADER.split(",").size, cols.size)
        assertEquals("HOLD", cols[2])
        assertEquals("1", cols[4]) // 자동 회전 켬
    }

    @Test fun writesOneRowPerNewSensorValue() {
        val dir = Files.createTempDirectory("posture").toFile()
        val rec = DevPostureRecorder()
        assertFalse(rec.record(Any()) { row(PostureScenario.NONE) }) // 시작 전에는 쓰지 않음
        val f = rec.start(dir, now)
        val sample = Any()
        assertTrue(rec.record(sample) { row(PostureScenario.HOLD) })
        assertFalse(rec.record(sample) { row(PostureScenario.HOLD) }) // 같은 센서값은 한 번만
        assertFalse(rec.record(null) { row(PostureScenario.HOLD) })
        assertTrue(rec.record(Any()) { row(PostureScenario.DEPART) })
        rec.stop()
        val lines = f.readLines()
        assertEquals(3, lines.size)
        assertEquals(PostureRecordRow.HEADER, lines[0])
        assertEquals(2, rec.rows)
        dir.deleteRecursively()
    }
}
