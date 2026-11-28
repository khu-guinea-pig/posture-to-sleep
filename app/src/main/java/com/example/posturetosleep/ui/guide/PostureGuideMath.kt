package com.example.posturetosleep.ui.guide

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.PostureDeviation
import com.example.posturetosleep.ui.intervention.PostureThresholds
import com.example.posturetosleep.ui.intervention.BodyFrame
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** 3차원 벡터(순수 값). */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Double get() = sqrt(this dot this)
    fun normalized(): Vec3 = length.let { if (it == 0.0) this else Vec3(x / it, y / it, z / it) }

    companion object {
        val X = Vec3(1.0, 0.0, 0.0)
        val Y = Vec3(0.0, 1.0, 0.0)
        val Z = Vec3(0.0, 0.0, 1.0)
    }
}

/** 회전 쿼터니언(w + xi + yj + zk). 3D 모델 회전에 쓴다. */
data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {
    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w
    )

    fun conjugate() = Quat(w, -x, -y, -z)

    fun rotate(v: Vec3): Vec3 {
        val r = this * Quat(0.0, v.x, v.y, v.z) * conjugate()
        return Vec3(r.x, r.y, r.z)
    }

    /** 3×3 회전 행렬, 열 우선(column-major) 9개. */
    fun toMat3(): DoubleArray = doubleArrayOf(
        1 - 2 * (y * y + z * z), 2 * (x * y + w * z), 2 * (x * z - w * y),
        2 * (x * y - w * z), 1 - 2 * (x * x + z * z), 2 * (y * z + w * x),
        2 * (x * z + w * y), 2 * (y * z - w * x), 1 - 2 * (x * x + y * y)
    )

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)

        fun axisAngle(axis: Vec3, degrees: Double): Quat {
            val a = axis.normalized()
            val h = Math.toRadians(degrees) / 2
            val s = sin(h)
            return Quat(cos(h), a.x * s, a.y * s, a.z * s)
        }

        /** X → Y → Z 순서로 돌린다(시험 화면의 360° 회전). */
        fun euler(xDeg: Double, yDeg: Double, zDeg: Double): Quat =
            axisAngle(Vec3.Z, zDeg) * axisAngle(Vec3.Y, yDeg) * axisAngle(Vec3.X, xDeg)
    }
}

/**
 * 캐릭터가 표현하는 자세. 판정([PostureDeviation])과 같은 두 축이다.
 * - [bodyRollDegrees]: 머리–발 축을 중심으로 몸이 구른 각도(−180~180). 0 = 바로 누움, +90 = 오른쪽으로 돌아누움,
 *   −90 = 왼쪽, ±180 = 엎드림. 판정의 좌우 각도(atan2(x, z))에서 180°를 뺀 값과 같다.
 * - [phonePitchDegrees]: 휴대폰 위쪽(머리 쪽 끝)이 수평보다 들린 각도(−90~90). 판정의 위아래 각도와 같다.
 */
data class CharacterPose(val bodyRollDegrees: Double, val phonePitchDegrees: Double) {
    /** 몸 전체 회전: 몸 축(X)을 중심으로 [bodyRollDegrees]. */
    val bodyRotation: Quat get() = Quat.axisAngle(Vec3.X, bodyRollDegrees)

    /**
     * 팔·휴대폰 회전(몸 기준). 수평이면서 몸 축에 수직인 축(월드 Z)을 중심으로 −[phonePitchDegrees] 돌려
     * 휴대폰 위쪽을 든다. 그 축을 몸 좌표로 쓰면 (0, sin φ, cos φ)이다(φ = 몸 구름).
     * 바로 누우면 몸의 좌우 축(팔이 발 쪽으로 내려오며 휴대폰이 선다), 옆으로 누우면 가슴→휴대폰 축(시선 축,
     * 휴대폰이 제자리에서 돈다)이 된다. 그래서 어떤 누운 자세에서도 팔이 몸 뒤로 넘어가지 않는다.
     */
    val phoneRotation: Quat get() {
        val r = Math.toRadians(bodyRollDegrees)
        return Quat.axisAngle(Vec3(0.0, sin(r), cos(r)), -phonePitchDegrees)
    }

    /** 엎드린 자세(화면이 위를 봄). 바로·옆으로 누운 자세 범위 밖이다. 앉은 자세도 같은 값이 나온다. */
    val isFaceDown: Boolean get() = abs(bodyRollDegrees) > FACE_DOWN_LIMIT_DEGREES

    /** 휴대폰이 거의 수직으로 섰다. 이때 몸 구름 각도는 정할 수 없다(0으로 둔다). */
    val isPhoneUpright: Boolean get() = abs(phonePitchDegrees) in UPRIGHT_LIMIT_DEGREES..(180.0 - UPRIGHT_LIMIT_DEGREES)

    /** 고개를 든(상체를 세운) 자세: 휴대폰이 수직을 넘어 화면이 위를 본다(11-29). */
    val isReclined: Boolean get() = phonePitchDegrees > 90.0

    /**
     * [연출, 11-29] 상체를 세운 각도. 휴대폰 각도가 [RAISE_START_DEGREES]를 넘으면 넘은 만큼 상체(`Upper` 노드)를
     * 세우고(최대 [MAX_RAISE_DEGREES]), 나머지만 팔로 기울인다. 높은 베개를 베고 휴대폰을 세워 보는 모습.
     * 상체와 팔이 같은 축(수평이면서 몸 축에 수직)으로 돌므로 휴대폰 방향(측정값)은 그대로다.
     */
    val bodyRaiseDegrees: Double get() =
        (phonePitchDegrees - RAISE_START_DEGREES).coerceIn(0.0, MAX_RAISE_DEGREES)

    /** 상체 회전(몸 좌표, 엉덩이 피벗). 축은 [phoneRotation]과 같다. */
    val upperRotation: Quat get() = pitchAxisRotation(-bodyRaiseDegrees)

    /** 상체를 세운 모델에서 팔·휴대폰 회전(상체 좌표). 상체 × 이 회전 = [phoneRotation]. */
    val armRotationWithUpper: Quat get() = pitchAxisRotation(-(phonePitchDegrees - bodyRaiseDegrees))

    private fun pitchAxisRotation(deg: Double): Quat {
        val r = Math.toRadians(bodyRollDegrees)
        return Quat.axisAngle(Vec3(0.0, sin(r), cos(r)), deg)
    }

    companion object {
        val SUPINE = CharacterPose(0.0, 0.0)
        const val FACE_DOWN_LIMIT_DEGREES = 120.0
        const val UPRIGHT_LIMIT_DEGREES = 80.0
        /** [시험값] 휴대폰 각도가 이것을 넘으면 상체를 세우기 시작한다. */
        const val RAISE_START_DEGREES = 75.0
        /** [시험값] 상체를 세우는 최대 각도. */
        const val MAX_RAISE_DEGREES = 55.0
        /**
         * 엎드림 표시를 쓸지(11-29: 연구 대상이 아니라 끔. 코드는 팀 결정 전까지 유지).
         * 끄면 화면이 위를 보는 값(|φ| > [FACE_DOWN_LIMIT_DEGREES])을 같은 중력의 다른 표현
         * (φ + 180°, 180° − θ) = "고개를 든 바로 누운 자세"로 바꿔 그린다.
         */
        const val ALLOW_FACE_DOWN = false
    }
}

/**
 * 중력 벡터 ↔ 캐릭터 자세. 순수 로직.
 *
 * 캐릭터 좌표계(모델 3종 공통): X = 머리(−)→발(+) 몸 축, Y = 바로 누웠을 때 가슴이 향하는 쪽(위), Z = 사람의 오른쪽.
 * 기본 자세에서 휴대폰은 화면이 아래(−Y), 위쪽이 머리 쪽(−X)을 향해 수평이다.
 * 휴대폰 축을 몸 좌표로 쓰면 x = +Z, y = −X, z = −Y 이다.
 *
 * 입력 중력은 Android 중력 센서 값의 의미 그대로 "위쪽 방향"(화면이 하늘을 보면 z = +9.81)이며,
 * 화면 회전을 보정한 내용 기준 좌표(내용 위쪽 = 머리)여야 한다. 회전 벡터가 있으면 [BodyFrame.virtualGravity] 값.
 * 좌표계 전체 정의는 시험 앱의 `GUIDE-COORDINATES.md`.
 *
 * [가정] 중력값(gx, gy, gz)은 휴대폰이 바닥에 대해 어떻게 기울었는지만 알려 준다. 그래서 다음을 가정한다.
 * - 침대에 누워 있고, 휴대폰을 세로로, 위쪽이 머리 쪽을 향하게 든다([com.example.posturetosleep.ui.intervention.BodyFrame]과 같은 가정).
 * - 몸 축은 수평이다. 기울기를 판정과 같은 두 축으로 나눈다: 휴대폰 y축(머리–발 축)을 중심으로 한 기울기 = "몸이 구름(좌우)",
 *   휴대폰 위쪽이 수평에서 들린 정도 = "휴대폰을 든 각도(위아래)".
 * - 중력축을 중심으로 한 회전(침대 위 어느 방향을 보고 누웠는지)과 팔다리 모양은 측정하지 않는다. 캐릭터의 팔다리는 연출이다.
 * - 화면이 위를 보면(gz > 0) 엎드림으로 표현된다. 앉은 자세도 같은 값이라 구분할 수 없다([CharacterPose.isFaceDown]).
 */
object PostureGuideMath {
    /** 내용 기준 중력(위쪽 = 머리) → 캐릭터 자세. 쓸 수 없는 값이면 null. */
    fun poseOf(g: GravityVector): CharacterPose? {
        if (!g.x.isFinite() || !g.y.isFinite() || !g.z.isFinite()) return null
        val n = Vec3(g.x, g.y, g.z)
        if (n.length < 1e-6) return null
        val u = n.normalized()
        // gravityOf의 역: (−sinφ·cosθ, sinθ, −cosφ·cosθ). θ ∈ [−90°, 90°], φ ∈ (−180°, 180°].
        val pitch = Math.toDegrees(asin(u.y.coerceIn(-1.0, 1.0)))
        val roll = if (hypot(u.x, u.z) < 1e-9) 0.0 else Math.toDegrees(atan2(-u.x, -u.z))
        if (!CharacterPose.ALLOW_FACE_DOWN && abs(roll) > CharacterPose.FACE_DOWN_LIMIT_DEGREES) {
            // 화면이 위를 봄: 엎드림 대신 같은 중력의 다른 표현 = 고개를 든(휴대폰을 수직 너머로 세운) 바로 누운 자세
            return CharacterPose(wrapDegrees(roll + 180.0), 180.0 - pitch)
        }
        return CharacterPose(roll, pitch)
    }

    /** 캐릭터 자세에서 휴대폰이 읽을 중력 방향(단위 벡터). [poseOf]의 역이며 검증에 쓴다. */
    fun gravityOf(p: CharacterPose): Vec3 {
        val phi = Math.toRadians(p.bodyRollDegrees)
        val th = Math.toRadians(p.phonePitchDegrees)
        return Vec3(-sin(phi) * cos(th), sin(th), -cos(phi) * cos(th))
    }

    /** 휴대폰 축(x, y, z)의 몸 좌표 기본값. */
    val PHONE_REST_AXES = listOf(Vec3.Z, Vec3.X * -1.0, Vec3.Y * -1.0)

    /**
     * 렌더링에 쓰는 회전을 그대로 적용했을 때 휴대폰이 읽을 중력 방향(휴대폰 축 기준).
     * 회전 = 몸([CharacterPose.bodyRotation]) × 팔([CharacterPose.phoneRotation] × [armOffset])
     *       × 휴대폰 노드([armOffset]⁻¹ × [phoneSpin]).
     * [spinDegrees] = 0이면 [gravityOf]와 같아야 한다(캐릭터의 휴대폰 방향 = 목표 자세의 휴대폰 방향).
     * 팔 연출 회전([armOffset])은 휴대폰 노드에서 되돌리므로 휴대폰 방향에 영향이 없다.
     */
    fun renderedPhoneGravity(p: CharacterPose, spinDegrees: Double = 0.0): Vec3 {
        val off = armOffset(p)
        // 상체를 세운 모델(Upper 노드) 기준: 몸 × 상체 × 팔. 상체가 없는 모델은 p.phoneRotation 하나로 같은 결과.
        val q = p.bodyRotation * p.upperRotation * p.armRotationWithUpper * off * off.conjugate() * phoneSpin(spinDegrees)
        val axes = PHONE_REST_AXES.map { q.rotate(it) }
        return Vec3(axes[0] dot Vec3.Y, axes[1] dot Vec3.Y, axes[2] dot Vec3.Y)
    }

    /** 엎드린 정도(0~1). |φ|가 100°에서 150°로 갈 때 부드럽게 0 → 1. 연출용. */
    fun proneBlend(rollDegrees: Double): Double {
        val t = ((abs(rollDegrees) - 100.0) / 50.0).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** [시험안] 엎드렸을 때 팔을 머리 앞쪽으로 뻗는 각도. */
    const val PRONE_ARM_DEGREES = 75.0

    /**
     * 팔 연출 회전(몸 좌표, 어깨 피벗, 몸의 좌우 축 Z 중심). 엎드리면 팔을 머리 앞으로 뻗어 휴대폰이 머리 앞 침대 위에 온다.
     * 측정값이 아닌 연출이며, 휴대폰 방향은 휴대폰 노드에서 되돌려 그대로 둔다.
     */
    fun armOffset(p: CharacterPose): Quat = Quat.axisAngle(Vec3.Z, PRONE_ARM_DEGREES * proneBlend(p.bodyRollDegrees))

    /**
     * 손에 든 휴대폰의 화면 안 회전(화면 법선 = 휴대폰 z = 몸 −Y 중심). 0 = 세로(위쪽이 머리 쪽),
     * ±90 = 가로. [spinDegrees] = 휴대폰 화면에서 본 머리 방향의 각도(위쪽에서 오른쪽으로 잰 값, [screenAngle]).
     * 판정은 몸 기준 가상 중력을 쓰므로 이 회전은 표시만 바꾼다.
     */
    fun phoneSpin(spinDegrees: Double): Quat = Quat.axisAngle(Vec3(0.0, -1.0, 0.0), spinDegrees)

    /**
     * 자세 변화 애니메이션용 보간. [t] = 0이면 [from], 1이면 [to]. 몸은 더 짧은 쪽으로 돌고(±180° 감기),
     * 휴대폰 각도는 직선으로 바뀐다. [t]에는 [easeInOut]을 거친 값을 넣는다.
     */
    fun interpolatePose(from: CharacterPose, to: CharacterPose, t: Double): CharacterPose {
        val k = t.coerceIn(0.0, 1.0)
        val roll = wrapDegrees(from.bodyRollDegrees + wrapDegrees(to.bodyRollDegrees - from.bodyRollDegrees) * k)
        val pitch = from.phonePitchDegrees + (to.phonePitchDegrees - from.phonePitchDegrees) * k
        return CharacterPose(roll, pitch)
    }

    /** 부드럽게 출발해 부드럽게 멈추는 곡선(0 → 1). 취침 유도 앱이라 급하게 움직이지 않게. */
    fun easeInOut(t: Double): Double {
        val k = t.coerceIn(0.0, 1.0)
        return k * k * (3 - 2 * k)
    }

    /** 화면 안의 방향 (x = 오른쪽, y = 위쪽)을 "위쪽에서 오른쪽으로(시계 방향) 잰 각도"로. */
    fun screenAngle(x: Double, y: Double): Double = Math.toDegrees(atan2(x, y))

    /**
     * 사용자가 휴대폰을 움직일 쪽(몸 기준, 목표 자세의 몸 회전을 적용하기 전 좌표). 화살표 끝이 이쪽을 가리킨다.
     * - 좌우([GuideAxis.ROLL]): +1 = 누운 사람의 오른쪽(+Z), −1 = 왼쪽(−Z)
     * - 위아래([GuideAxis.PITCH]): +1 = 발 쪽(+X, 휴대폰을 가슴 쪽으로 내리며 세움), −1 = 머리 쪽(−X, 얼굴 위로 올리며 눕힘)
     * 방향이 0이면 null.
     */
    fun bodyDirection(axis: GuideAxis, direction: Int): Vec3? = when {
        direction == 0 -> null
        axis == GuideAxis.ROLL -> Vec3.Z * direction.toDouble()
        axis == GuideAxis.PITCH -> Vec3.X * direction.toDouble()
        else -> null
    }

    /** 화면·기록용 교정 방향 이름. */
    fun directionLabel(axis: GuideAxis, direction: Int): String = when {
        direction == 0 || axis == GuideAxis.NONE -> "없음"
        axis == GuideAxis.ROLL -> if (direction > 0) "오른쪽" else "왼쪽"
        else -> if (direction > 0) "발 쪽" else "머리 쪽"
    }

    fun wrapDegrees(d: Double): Double {
        var x = d % 360.0
        if (x > 180) x -= 360
        if (x <= -180) x += 360
        return x
    }
}

/**
 * 각도를 0°, 90°, 180°, 270° 중 하나로 고른다. 경계(45°)에서 깜빡이지 않도록 지금 값에서 [hysteresisDegrees]만큼
 * 더 넘어가야 바꾼다. 가로·세로 판단(안내 화면 방향, 캐릭터의 휴대폰 방향)에 쓴다.
 */
class QuarterTurnTracker(private val hysteresisDegrees: Double = 20.0) {
    var degrees: Int = 0
        private set

    fun update(angle: Double?): Int {
        if (angle == null || !angle.isFinite()) return degrees
        val diff = PostureGuideMath.wrapDegrees(angle - degrees)
        if (abs(diff) > 45.0 + hysteresisDegrees) {
            degrees = (Math.round(PostureGuideMath.wrapDegrees(angle) / 90.0).toInt() * 90).mod(360)
        }
        return degrees
    }

    fun reset() { degrees = 0 }
}

/** 화살표가 안내하는 축. */
enum class GuideAxis { NONE, ROLL, PITCH }

/** 한 시점의 안내 내용. */
data class GuideFrame(
    val targetPose: CharacterPose,
    val currentPose: CharacterPose?,
    /** 판정과 같은 좌우·위아래 차이(°, 현재 − 목표). 현재값이 없으면 null. */
    val deviation: PostureDeviation.Result?,
    /** 지금 보여 줄 화살표 축. */
    val axis: GuideAxis,
    /** +1 = 몸을 오른쪽으로 돌리거나 휴대폰 위쪽을 들기, −1 = 반대, 0 = 없음. */
    val direction: Int
)

/**
 * 안내 계산. 순수 로직이며 시각은 단조 증가 시계(ms)를 넣는다.
 * - 현재 중력은 지수 이동 평균으로 흔들림을 줄인다([GuideConfig.smoothingMs]).
 * - 화살표는 기준 대비 더 많이 벗어난 축 하나만 보여 준다. 축을 바꿀 때는 다른 축이
 *   [GuideConfig.axisSwitchRatio]배 이상 커야 바꾼다(깜빡임 방지).
 * - 각도 차이가 [GuideConfig.deadbandDegrees] 미만인 축은 방향을 안내하지 않는다.
 */
class PostureGuideTracker(var config: GuideConfig = GuideConfig()) {
    private var smoothed: Vec3? = null
    private var lastMs = 0L
    var axis: GuideAxis = GuideAxis.NONE
        private set

    fun reset() {
        smoothed = null
        axis = GuideAxis.NONE
    }

    fun update(
        current: GravityVector?,
        target: GravityVector,
        nowMs: Long,
        thresholds: PostureThresholds = PostureThresholds()
    ): GuideFrame? {
        val targetPose = PostureGuideMath.poseOf(target) ?: return null
        val cur = current?.let { smooth(it, nowMs) }
        val curVec = cur?.let { GravityVector(it.x, it.y, it.z) }
        val deviation = curVec?.let { PostureDeviation.compute(it, target, thresholds) }
        val currentPose = curVec?.let { PostureGuideMath.poseOf(it) }
        if (deviation == null || currentPose == null) {
            axis = GuideAxis.NONE
            return GuideFrame(targetPose, currentPose, deviation, GuideAxis.NONE, 0)
        }
        val rollPart = abs(deviation.rollDiffDegrees) / thresholds.rollDegrees
        val pitchPart = abs(deviation.pitchDiffDegrees) / thresholds.pitchDegrees
        val rollOk = abs(deviation.rollDiffDegrees) >= config.deadbandDegrees
        val pitchOk = abs(deviation.pitchDiffDegrees) >= config.deadbandDegrees
        axis = when {
            !rollOk && !pitchOk -> GuideAxis.NONE
            !pitchOk -> GuideAxis.ROLL
            !rollOk -> GuideAxis.PITCH
            axis == GuideAxis.ROLL && pitchPart < rollPart * config.axisSwitchRatio -> GuideAxis.ROLL
            axis == GuideAxis.PITCH && rollPart < pitchPart * config.axisSwitchRatio -> GuideAxis.PITCH
            else -> if (rollPart >= pitchPart) GuideAxis.ROLL else GuideAxis.PITCH
        }
        // 방향은 캐릭터와 같은 분해(몸 구름·휴대폰 기울기)로 정한다: 목표 − 현재.
        val need = when (axis) {
            GuideAxis.ROLL -> PostureGuideMath.wrapDegrees(targetPose.bodyRollDegrees - currentPose.bodyRollDegrees)
            GuideAxis.PITCH -> PostureGuideMath.wrapDegrees(targetPose.phonePitchDegrees - currentPose.phonePitchDegrees)
            GuideAxis.NONE -> 0.0
        }
        val direction = if (axis == GuideAxis.NONE || need == 0.0) 0 else if (need > 0) 1 else -1
        return GuideFrame(targetPose, currentPose, deviation, axis, direction)
    }

    private fun smooth(g: GravityVector, nowMs: Long): Vec3? {
        val v = Vec3(g.x, g.y, g.z)
        if (!v.x.isFinite() || !v.y.isFinite() || !v.z.isFinite() || v.length < 1e-6) return smoothed
        val prev = smoothed
        val tau = config.smoothingMs
        val next = if (prev == null || tau <= 0 || nowMs <= lastMs) {
            if (prev == null || tau <= 0) v else prev
        } else {
            val a = 1 - exp(-(nowMs - lastMs).toDouble() / tau)
            prev + (v - prev) * a
        }
        lastMs = nowMs
        smoothed = next
        return next
    }
}
