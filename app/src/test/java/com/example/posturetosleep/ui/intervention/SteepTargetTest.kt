package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 11-29 실험 로그(높은 베개)로 만든 회귀 테스트. */
class SteepTargetTest {
    /** 로그 01:21:29 목표 저장 값: 휴대폰을 약 75° 세움. */
    private val target = GravityVector(-0.5222, 9.5068, -2.3633)

    @Test
    fun steepTargetsUseContentFrame() {
        assertEquals(true, BodyFrame.preferContentFrame(target))
        assertEquals(false, BodyFrame.preferContentFrame(GravityVector(0.0, 0.0, -9.81)))      // 바로 누움
        assertEquals(false, BodyFrame.preferContentFrame(GravityVector(-9.81, 0.0, 0.0)))      // 옆으로 누움
        assertEquals(false, BodyFrame.preferContentFrame(GravityVector(0.0, 4.905, -8.495)))  // 휴대폰 30°
    }

    /** 로그에서 몸을 옆으로 돌린 순간들: 화면 회전만 보정한 중력으로 판정하면 흑백 단계(판정값 > 26.7)가 된다. */
    @Test
    fun bodyRollWhileReclinedReachesGrayscale() {
        val rolled = listOf(
            GravityVector(-8.6421, 4.6279, -0.2578), // 01:21:41 (기록된 판정 21.9: 경고에 그침)
            GravityVector(8.7911, 4.0718, -1.5188),  // 01:21:50 (24.4)
            GravityVector(8.7066, 4.4629, -0.6693)   // 01:22:09 (27.7)
        )
        for (g in rolled) {
            val d = PostureDeviation.compute(g, target)!!
            assertTrue("$g → ${d.equivalentDegrees}", d.equivalentDegrees > 26.7)
        }
        // 목표 근처(로그 01:21:32)는 그대로 자세 안
        val near = PostureDeviation.compute(GravityVector(-0.5735, 9.6366, -1.7253), target)!!
        assertTrue(near.equivalentDegrees < 20.0)
    }
}
