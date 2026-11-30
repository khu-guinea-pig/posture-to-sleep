package com.example.posturetosleep.ui.guide

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class PostureGuideMathTest {
    private val eps = 1e-9

    @Test
    fun supineHoldingPhoneAboveFaceIsNeutral() {
        val p = PostureGuideMath.poseOf(GravityVector(0.0, 0.0, -9.81))!!
        assertEquals(0.0, p.bodyRollDegrees, eps)
        assertEquals(0.0, p.phonePitchDegrees, eps)
    }

    @Test
    fun lyingOnRightSideIsPositiveRoll() {
        // 오른쪽으로 누워 휴대폰을 앞에 세로로 들면 화면 오른쪽(x)이 아래 → 위쪽 성분 gx < 0
        val p = PostureGuideMath.poseOf(GravityVector(-9.81, 0.0, 0.0))!!
        assertEquals(90.0, p.bodyRollDegrees, eps)
    }

    @Test
    fun raisingPhoneTopIsPositivePitch() {
        val p = PostureGuideMath.poseOf(GravityVector(0.0, 6.94, -6.94))!!
        assertEquals(0.0, p.bodyRollDegrees, eps)
        assertEquals(45.0, p.phonePitchDegrees, 1e-3)
    }

    @Test
    fun poseRoundTripsToSameGravityDirection() {
        val rnd = Random(7)
        repeat(2000) {
            val g = GravityVector(rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0))
            val pose = PostureGuideMath.poseOf(g) ?: return@repeat
            val back = PostureGuideMath.gravityOf(pose)
            val n = Vec3(g.x, g.y, g.z).normalized()
            assertEquals(n.x, back.x, 1e-9)
            assertEquals(n.y, back.y, 1e-9)
            assertEquals(n.z, back.z, 1e-9)
        }
    }

    /** 렌더링에 쓰는 쿼터니언을 적용한 캐릭터의 휴대폰 방향이 목표 중력과 같은지. */
    @Test
    fun renderedPhoneMatchesTargetGravity() {
        val rnd = Random(11)
        repeat(2000) {
            val g = GravityVector(rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0))
            val pose = PostureGuideMath.poseOf(g) ?: return@repeat
            val rendered = PostureGuideMath.renderedPhoneGravity(pose)
            val n = Vec3(g.x, g.y, g.z).normalized()
            assertEquals(0.0, (rendered - n).length, 1e-9)
        }
    }

    /** 사용자 지정 임시 입력 4개(2026-11-28): 계산 결과와 화면 기대 결과. */
    @Test
    fun userTestVectors() {
        data class Case(val name: String, val g: GravityVector, val roll: Double, val pitch: Double)
        val cases = listOf(
            Case("바로 누움", GravityVector(0.0, 0.0, -9.81), 0.0, 0.0),       // 몸 0°, 휴대폰 0°
            Case("오른쪽", GravityVector(-9.81, 0.0, 0.0), 90.0, 0.0),        // 오른쪽으로 90°
            Case("왼쪽", GravityVector(9.81, 0.0, 0.0), -90.0, 0.0),          // 왼쪽으로 90°
            Case("휴대폰 30°", GravityVector(0.0, 4.905, -8.495), 0.0, 30.0)  // 몸은 누운 채 휴대폰만 30°
        )
        for (c in cases) {
            val p = PostureGuideMath.poseOf(c.g)!!
            println("${c.name}: g=(${c.g.x}, ${c.g.y}, ${c.g.z}) → 몸 ${"%.2f".format(p.bodyRollDegrees)}°, 휴대폰 ${"%.2f".format(p.phonePitchDegrees)}°")
            // 입력이 소수 셋째 자리로 반올림돼 있어(4.905, −8.495 → 30.002°) 0.01° 허용
            assertEquals(c.name, c.roll, p.bodyRollDegrees, 0.01)
            assertEquals(c.name, c.pitch, p.phonePitchDegrees, 0.01)
            assertEquals(c.name, false, p.isFaceDown)
            // 렌더링 회전을 적용한 캐릭터의 휴대폰이 입력과 같은 중력을 읽는다
            val n = Vec3(c.g.x, c.g.y, c.g.z).normalized()
            assertEquals(c.name, 0.0, (PostureGuideMath.renderedPhoneGravity(p) - n).length, 1e-4)
        }
    }

    /** 화면이 위를 보는 값(gz > 0)은 엎드림이 아니라 고개를 든 자세로 표현된다(11-29). 사용자 예시 값. */
    @Test
    fun screenFacingUpIsReclinedNotFaceDown() {
        val p = PostureGuideMath.poseOf(GravityVector(-0.77, 6.07, 7.66))!!
        assertEquals(false, p.isFaceDown)
        assertEquals(true, p.isReclined)
        assertEquals(-5.7, p.bodyRollDegrees, 0.1)
        assertEquals(141.7, p.phonePitchDegrees, 0.1)
        assertEquals(55.0, p.bodyRaiseDegrees, 1e-9) // 상체 최대로 세움
    }

    /** 높은 베개(고개 듦): 상체를 세워도 휴대폰 방향(측정값)은 그대로이고, 옆으로 누운 경우에도 같다. */
    @Test
    fun reclinedRaiseKeepsPhoneOrientation() {
        for (roll in listOf(0.0, 30.0, -45.0, 80.0)) {
            for (pitch in listOf(60.0, 80.0, 100.0, 120.0, 150.0)) {
                val p = CharacterPose(roll, pitch)
                val g = PostureGuideMath.gravityOf(p)
                assertEquals("$p", 0.0, (PostureGuideMath.renderedPhoneGravity(p) - g).length, 1e-9)
            }
        }
        assertEquals(0.0, CharacterPose(0.0, 70.0).bodyRaiseDegrees, eps)
        assertEquals(35.0, CharacterPose(0.0, 110.0).bodyRaiseDegrees, eps)
        // 고개를 든 자세의 중력 → 다시 같은 자세(엎드림으로 뒤집히지 않음)
        val back = PostureGuideMath.poseOf(PostureGuideMath.gravityOf(CharacterPose(0.0, 110.0)).let { GravityVector(it.x, it.y, it.z) })!!
        assertEquals(0.0, back.bodyRollDegrees, 1e-6)
        assertEquals(110.0, back.phonePitchDegrees, 1e-6)
    }

    /** 옆으로 누운 자세에서 작은 흔들림이 휴대폰 각도를 크게 바꾸지 않는다(수정 전에는 ±180°까지 튐). */
    @Test
    fun sideLyingIsStableUnderNoise() {
        val p = PostureGuideMath.poseOf(GravityVector(-9.8, 0.1, 0.05))!!
        assertEquals(90.0, p.bodyRollDegrees, 0.5)
        assertEquals(0.0, p.phonePitchDegrees, 1.0)
    }

    /** 캐릭터 각도 = 판정([PostureDeviation])의 좌우·위아래 각도(좌우는 180° 차이). 화면 숫자와 캐릭터가 같은 축. */
    @Test
    fun poseUsesSameAxesAsJudgement() {
        val rnd = Random(3)
        val ref = GravityVector(0.0, 0.0, -9.81)
        repeat(500) {
            val g = GravityVector(rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0), rnd.nextDouble(-10.0, 10.0))
            val p = PostureGuideMath.poseOf(g) ?: return@repeat
            val d = com.example.posturetosleep.ui.intervention.PostureDeviation.compute(g, ref) ?: return@repeat
            if (abs(p.phonePitchDegrees) > 85) return@repeat // 거의 수직이거나 고개를 든 표현(φ+180°, 180°−θ)으로 바뀐 값
            assertEquals(d.pitchDiffDegrees, p.phonePitchDegrees, 1e-6)
            assertEquals(0.0, PostureGuideMath.wrapDegrees(d.rollDiffDegrees - p.bodyRollDegrees), 1e-6)
        }
    }

    /** 엎드리면 팔을 머리 앞으로 뻗는 연출을 하지만, 휴대폰 방향(측정값)은 그대로다. */
    @Test
    fun proneArmPoseKeepsPhoneOrientation() {
        assertEquals(0.0, PostureGuideMath.proneBlend(90.0), eps)
        assertEquals(1.0, PostureGuideMath.proneBlend(180.0), eps)
        for (g in listOf(GravityVector(0.0, 0.0, 9.81), GravityVector(0.0, 4.905, 8.495), GravityVector(-3.0, 2.0, 9.0))) {
            val p = PostureGuideMath.poseOf(g)!!
            val n = Vec3(g.x, g.y, g.z).normalized()
            assertEquals(0.0, (PostureGuideMath.renderedPhoneGravity(p) - n).length, 1e-9)
        }
        // 엎드림 표시(코드는 유지, 기본 꺼짐): 팔 연출 회전이 실제로 걸린다(팔이 머리 쪽 −X로 간다)
        val prone = CharacterPose(180.0, 0.0)
        val armTip = PostureGuideMath.armOffset(prone).rotate(Vec3.Y)
        assert(armTip.x < -0.9) { "arm=$armTip" }
    }

    /** 가로로 든 휴대폰: 캐릭터 손의 휴대폰에서 본 머리 방향 각도 = 회전 각도. */
    @Test
    fun phoneSpinMatchesHeadAngleOnScreen() {
        val pose = CharacterPose.SUPINE
        for (spin in listOf(0.0, 90.0, 180.0, -90.0)) {
            val q = pose.bodyRotation * pose.phoneRotation * PostureGuideMath.phoneSpin(spin)
            val x = q.rotate(PostureGuideMath.PHONE_REST_AXES[0])
            val y = q.rotate(PostureGuideMath.PHONE_REST_AXES[1])
            val head = Vec3.X * -1.0 // 몸 좌표의 머리 쪽
            val angle = PostureGuideMath.screenAngle(head dot x, head dot y)
            assertEquals(0.0, PostureGuideMath.wrapDegrees(angle - spin), 1e-9)
        }
        // 화면 안 회전은 판정용(몸 기준) 값이 아니라 표시만 바꾼다: 화면 법선(z) 성분은 그대로
        val g0 = PostureGuideMath.renderedPhoneGravity(CharacterPose(20.0, 10.0))
        val g90 = PostureGuideMath.renderedPhoneGravity(CharacterPose(20.0, 10.0), 90.0)
        assertEquals(g0.z, g90.z, 1e-9)
    }

    @Test
    fun quarterTurnHasHysteresis() {
        val t = QuarterTurnTracker(hysteresisDegrees = 20.0)
        assertEquals(0, t.update(50.0))   // 45°를 조금 넘어서는 안 바뀜
        assertEquals(90, t.update(70.0))  // 65° 넘으면 가로
        assertEquals(90, t.update(40.0))  // 되돌아와도 바로 안 바뀜
        assertEquals(0, t.update(20.0))   // 충분히 돌아오면 세로
        assertEquals(270, t.update(-80.0))
        assertEquals(270, t.update(null))
    }

    /** 애니메이션: 끝점이 정확하고, 몸은 더 짧은 쪽으로 돈다(170° → −170°는 20°만). */
    @Test
    fun poseInterpolationTakesShortWay() {
        val from = CharacterPose(-30.0, 0.0)
        val to = CharacterPose(60.0, 30.0)
        assertEquals(from, PostureGuideMath.interpolatePose(from, to, 0.0))
        val end = PostureGuideMath.interpolatePose(from, to, 1.0)
        assertEquals(60.0, end.bodyRollDegrees, eps)
        assertEquals(30.0, end.phonePitchDegrees, eps)
        val mid = PostureGuideMath.interpolatePose(CharacterPose(170.0, 0.0), CharacterPose(-170.0, 0.0), 0.5)
        assertEquals(180.0, abs(mid.bodyRollDegrees), 1e-9)
        // 부드러운 출발·멈춤, 단조 증가
        assertEquals(0.0, PostureGuideMath.easeInOut(0.0), eps)
        assertEquals(1.0, PostureGuideMath.easeInOut(1.0), eps)
        var prev = -1.0
        for (i in 0..20) { val v = PostureGuideMath.easeInOut(i / 20.0); assert(v >= prev); prev = v }
    }

    @Test
    fun invalidGravityHasNoPose() {
        assertNull(PostureGuideMath.poseOf(GravityVector(0.0, 0.0, 0.0)))
        assertNull(PostureGuideMath.poseOf(GravityVector(Double.NaN, 0.0, 1.0)))
    }

    @Test
    fun quaternionMatrixMatchesRotate() {
        val q = Quat.euler(30.0, -50.0, 120.0)
        val m = q.toMat3()
        val v = Vec3(0.3, -1.2, 2.0)
        val r = q.rotate(v)
        assertEquals(r.x, m[0] * v.x + m[3] * v.y + m[6] * v.z, eps)
        assertEquals(r.y, m[1] * v.x + m[4] * v.y + m[7] * v.z, eps)
        assertEquals(r.z, m[2] * v.x + m[5] * v.y + m[8] * v.z, eps)
    }

    @Test
    fun arrowPointsTowardTargetRoll() {
        val t = PostureGuideTracker(GuideConfig(smoothingMs = 0.0))
        // 목표: 오른쪽으로 40° 돌아누움, 현재: 바로 누움 → 오른쪽으로 돌기(+1)
        val target = PostureGuideMath.gravityOf(CharacterPose(40.0, 0.0)).let { GravityVector(it.x, it.y, it.z) }
        val f = t.update(GravityVector(0.0, 0.0, -9.81), target, 0)!!
        assertEquals(GuideAxis.ROLL, f.axis)
        assertEquals(1, f.direction)
        // 반대로 현재가 더 오른쪽이면 왼쪽으로(−1)
        val f2 = PostureGuideTracker(GuideConfig(smoothingMs = 0.0))
            .update(PostureGuideMath.gravityOf(CharacterPose(70.0, 0.0)).let { GravityVector(it.x, it.y, it.z) }, target, 0)!!
        assertEquals(-1, f2.direction)
    }

    @Test
    fun arrowPointsTowardTargetPitch() {
        val t = PostureGuideTracker(GuideConfig(smoothingMs = 0.0))
        val target = PostureGuideMath.gravityOf(CharacterPose(0.0, 60.0)).let { GravityVector(it.x, it.y, it.z) }
        val f = t.update(GravityVector(0.0, 0.0, -9.81), target, 0)!!
        assertEquals(GuideAxis.PITCH, f.axis)
        assertEquals(1, f.direction)
    }

    @Test
    fun axisDoesNotFlickerNearTie() {
        val t = PostureGuideTracker(GuideConfig(smoothingMs = 0.0, axisSwitchRatio = 1.25))
        val target = GravityVector(0.0, 0.0, -9.81)
        // 좌우 20°(기준 15° → 1.33) vs 위아래 30°(기준 30° → 1.0): 좌우
        val a = PostureGuideMath.gravityOf(CharacterPose(20.0, 30.0)).let { GravityVector(it.x, it.y, it.z) }
        assertEquals(GuideAxis.ROLL, t.update(a, target, 0)!!.axis)
        // 위아래가 좌우보다 조금 커져도(1.2 / 1.07 ≈ 1.13배 < 1.25배) 좌우를 유지
        val b = PostureGuideMath.gravityOf(CharacterPose(16.0, 36.0)).let { GravityVector(it.x, it.y, it.z) }
        assertEquals(GuideAxis.ROLL, t.update(b, target, 1)!!.axis)
        // 충분히 커지면 바꾼다
        val c = PostureGuideMath.gravityOf(CharacterPose(8.0, 45.0)).let { GravityVector(it.x, it.y, it.z) }
        assertEquals(GuideAxis.PITCH, t.update(c, target, 2)!!.axis)
    }

    /** 시험 화면의 네 재현 버튼과 같은 자세: 화살표가 기대한 몸 기준 방향을 가리키는지. */
    @Test
    fun fourReproducedCorrectionsPointTheRightWay() {
        fun g(p: CharacterPose) = PostureGuideMath.gravityOf(p).let { GravityVector(it.x * 9.81, it.y * 9.81, it.z * 9.81) }
        val goal = g(CharacterPose(0.0, 20.0))
        val cases = listOf(
            Triple(CharacterPose(30.0, 20.0), GuideAxis.ROLL, -1),    // 오른쪽으로 너무 돌아누움 → 왼쪽
            Triple(CharacterPose(-30.0, 20.0), GuideAxis.ROLL, 1),    // 왼쪽으로 너무 → 오른쪽
            Triple(CharacterPose(0.0, 70.0), GuideAxis.PITCH, -1),    // 휴대폰을 너무 세움 → 머리 쪽
            Triple(CharacterPose(0.0, -30.0), GuideAxis.PITCH, 1)     // 얼굴 쪽으로 너무 눕힘 → 발 쪽
        )
        val labels = listOf("왼쪽", "오른쪽", "머리 쪽", "발 쪽")
        cases.forEachIndexed { i, (now, axis, dir) ->
            val f = PostureGuideTracker(GuideConfig(smoothingMs = 0.0)).update(g(now), goal, 0)!!
            assertEquals(axis, f.axis)
            assertEquals(dir, f.direction)
            assertEquals(labels[i], PostureGuideMath.directionLabel(f.axis, f.direction))
        }
    }

    @Test
    fun bodyDirectionUsesUserLeftRightAndHeadFeet() {
        // 몸 좌표: Z = 사람의 오른쪽, X = 발 쪽
        assertEquals(Vec3.Z, PostureGuideMath.bodyDirection(GuideAxis.ROLL, 1))
        assertEquals(Vec3.Z * -1.0, PostureGuideMath.bodyDirection(GuideAxis.ROLL, -1))
        assertEquals(Vec3.X, PostureGuideMath.bodyDirection(GuideAxis.PITCH, 1))
        assertEquals(Vec3.X * -1.0, PostureGuideMath.bodyDirection(GuideAxis.PITCH, -1))
        assertNull(PostureGuideMath.bodyDirection(GuideAxis.ROLL, 0))
    }

    @Test
    fun smallDifferenceShowsNoArrow() {
        val t = PostureGuideTracker(GuideConfig(smoothingMs = 0.0, deadbandDegrees = 3.0))
        val target = GravityVector(0.0, 0.0, -9.81)
        val near = PostureGuideMath.gravityOf(CharacterPose(1.0, 1.5)).let { GravityVector(it.x, it.y, it.z) }
        val f = t.update(near, target, 0)!!
        assertEquals(GuideAxis.NONE, f.axis)
        assertEquals(0, f.direction)
    }

    @Test
    fun smoothingDampsSuddenJump() {
        val t = PostureGuideTracker(GuideConfig(smoothingMs = 250.0))
        val target = GravityVector(0.0, 0.0, -9.81)
        t.update(GravityVector(0.0, 0.0, -9.81), target, 0)
        val jumped = PostureGuideMath.gravityOf(CharacterPose(60.0, 0.0)).let { GravityVector(it.x * 9.81, it.y * 9.81, it.z * 9.81) }
        val f = t.update(jumped, target, 50)!! // 0.05초 뒤: 아직 일부만 따라감
        assertNotNull(f.currentPose)
        val roll = f.currentPose!!.bodyRollDegrees
        assert(roll > 1.0 && roll < 30.0) { "roll=$roll" }
        val settled = t.update(jumped, target, 3_000)!!
        assert(abs(settled.currentPose!!.bodyRollDegrees - 60.0) < 1.0)
    }
}
