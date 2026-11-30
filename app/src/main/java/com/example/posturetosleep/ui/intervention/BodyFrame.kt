package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import kotlin.math.sqrt

/**
 * 회전 벡터로 "몸 기준" 중력을 만든다. 순수 로직.
 *
 * 문제: 자동 회전이 꺼져 있으면 손에서 휴대폰을 세로↔가로로 돌린 것과 몸이 구른 것을
 * 중력값만으로는 구분할 수 없다(2026-11-27 시험에서 손으로 돌린 것이 38~48°로 계산됨).
 *
 * 방법:
 * 1. 세션을 시작할 때 "머리 방향"을 실제 공간 기준(수평)으로 한 번 고정한다([headAxis]).
 *    이때 보이는 내용의 위쪽이 머리 쪽을 향한다고 가정한다(세로로, 위쪽을 머리 쪽으로 들기).
 * 2. 매 순간 화면이 향하는 방향(화면 법선)과 고정한 머리 방향으로 가상의 휴대폰 자세를 만든다.
 *    "화면은 지금 방향 그대로, 내용 위쪽은 머리 쪽으로" 든 휴대폰이다.
 * 3. 그 가상 휴대폰이 읽을 중력값([virtualGravity])을 [PostureDeviation.compute]에 넣는다.
 *
 * 손에서 화면 방향 그대로 돌리면 화면 법선이 바뀌지 않으므로 결과도 바뀌지 않는다.
 *
 * 회전 행렬 r은 SensorManager.getRotationMatrixFromVector(TYPE_GAME_ROTATION_VECTOR)의
 * 3×3 행 우선 행렬이며 world = r · device, world z축이 위쪽이다. 회전 벡터는 A가 넘겨줘야 한다.
 */
object BodyFrame {
    private const val G = 9.81
    /** 수평 성분이 이보다 작으면 방향을 믿지 않는다(거의 수직). */
    private const val MIN_HORIZONTAL = 0.3
    /** 머리 방향이 화면 법선과 거의 나란하면 가상 자세를 만들 수 없다. */
    private const val MIN_IN_PLANE = 0.2

    fun deviceToWorld(r: DoubleArray, v: DoubleArray) = doubleArrayOf(
        r[0] * v[0] + r[1] * v[1] + r[2] * v[2],
        r[3] * v[0] + r[4] * v[1] + r[5] * v[2],
        r[6] * v[0] + r[7] * v[1] + r[8] * v[2]
    )

    /** 보이는 내용의 위쪽(+y) 방향을 휴대폰 좌표로. */
    fun contentUp(rotation: Int): DoubleArray = when (rotation) {
        PostureDeviation.ROTATION_90 -> doubleArrayOf(1.0, 0.0, 0.0)
        PostureDeviation.ROTATION_180 -> doubleArrayOf(0.0, -1.0, 0.0)
        PostureDeviation.ROTATION_270 -> doubleArrayOf(-1.0, 0.0, 0.0)
        else -> doubleArrayOf(0.0, 1.0, 0.0)
    }

    /** 보이는 내용의 오른쪽(+x) 방향을 휴대폰 좌표로. */
    fun contentRight(rotation: Int): DoubleArray = when (rotation) {
        PostureDeviation.ROTATION_90 -> doubleArrayOf(0.0, -1.0, 0.0)
        PostureDeviation.ROTATION_180 -> doubleArrayOf(-1.0, 0.0, 0.0)
        PostureDeviation.ROTATION_270 -> doubleArrayOf(0.0, 1.0, 0.0)
        else -> doubleArrayOf(1.0, 0.0, 0.0)
    }

    private fun horizontalUnit(v: DoubleArray): DoubleArray? {
        val len = sqrt(v[0] * v[0] + v[1] * v[1])
        return if (len < MIN_HORIZONTAL) null else doubleArrayOf(v[0] / len, v[1] / len, 0.0)
    }

    /**
     * 머리 방향(수평 단위 벡터, world). 내용 위쪽의 수평 성분을 쓰고, 그것이 거의 수직이면
     * 내용 오른쪽의 수평 성분을 쓴다(부호는 목표·현재에 똑같이 적용되므로 결과에 영향이 없다).
     */
    fun headAxis(r: DoubleArray, rotation: Int): DoubleArray? =
        horizontalUnit(deviceToWorld(r, contentUp(rotation)))
            ?: horizontalUnit(deviceToWorld(r, contentRight(rotation)))

    /**
     * [시험안, 11-29] 머리 방향 = 목표 저장 순간의 "내용 위쪽" 방향을 그대로(3D, 단위 벡터).
     *
     * [headAxis]는 수평으로 눌러 쓰므로 완전히 누운 자세만 가정한다. 베개를 높게 베고 휴대폰을 세워 보면
     * 내용 위쪽이 거의 하늘을 향해 수평 성분이 사라지고, 내용 오른쪽으로 대신해 머리 방향이 90° 틀어졌다.
     * 3D 그대로 쓰면 저장 순간 [virtualGravity]가 실제 중력(내용 기준)과 정확히 같고, 그 뒤 화면 안 회전(가로 보기)이나
     * 몸 구름도 지금처럼 처리된다. (기기 시험 앱에서 검증 후 이식)
     */
    fun headAxis3D(r: DoubleArray, rotation: Int): DoubleArray? {
        val v = deviceToWorld(r, contentUp(rotation))
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        return if (len < 1e-6) null else doubleArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }

    /**
     * [시험안, 11-29] 목표가 "휴대폰을 세워 본" 자세(내용 위쪽이 [STEEP_TARGET_DEGREES] 이상 들림, 높은 베개·고개 든 자세)면
     * 몸 기준 가상 중력 대신 화면 회전만 보정한 중력으로 판정한다.
     *
     * 이유(실험 로그 11-29 01:21): 휴대폰을 거의 세워 보면 몸을 옆으로 굴리는 움직임이 휴대폰을 시선 축(화면 법선)으로
     * 돌리는 것과 같아져서, 가상 중력의 "손에서 돌림 무시" 처리가 몸 구름까지 지워 버렸다(원시 중력은 60° 바뀌었는데
     * 판정에는 약 20°만 남음). 대신 이 자세에서 자동 회전을 끈 채 휴대폰만 가로로 돌리면 자세 변화로 보일 수 있다
     * (화면이 실제로 돌아가는 경우는 화면 회전 보정으로 문제없음).
     * 판정을 부르는 쪽(A의 30초 판정 포함)이 이 값을 보고 어떤 중력을 넣을지 고른다.
     */
    fun preferContentFrame(targetContent: GravityVector): Boolean {
        val n = sqrt(targetContent.x * targetContent.x + targetContent.y * targetContent.y + targetContent.z * targetContent.z)
        if (!n.isFinite() || n < 1e-6) return false
        return Math.toDegrees(kotlin.math.asin((targetContent.y / n).coerceIn(-1.0, 1.0))) >= STEEP_TARGET_DEGREES
    }

    /** [시험값] 이 각도 이상 세운 휴대폰을 목표로 하면 화면 회전만 보정한 중력으로 판정한다. */
    const val STEEP_TARGET_DEGREES = 50.0

    /** 화면 법선(world). */
    fun screenNormal(r: DoubleArray) = doubleArrayOf(r[2], r[5], r[8])

    /** 화면 방향 그대로, 내용 위쪽을 [head] 쪽으로 든 가상 휴대폰의 중력값. 만들 수 없으면 null. */
    fun virtualGravity(r: DoubleArray, head: DoubleArray): GravityVector? {
        val n = screenNormal(r)
        val d = head[0] * n[0] + head[1] * n[1] + head[2] * n[2]
        val y = doubleArrayOf(head[0] - d * n[0], head[1] - d * n[1], head[2] - d * n[2])
        val len = sqrt(y[0] * y[0] + y[1] * y[1] + y[2] * y[2])
        if (len < MIN_IN_PLANE) return null
        for (i in 0..2) y[i] /= len
        // x' = y' × z'
        val x = doubleArrayOf(
            y[1] * n[2] - y[2] * n[1],
            y[2] * n[0] - y[0] * n[2],
            y[0] * n[1] - y[1] * n[0]
        )
        // 위쪽(world z)을 가상 휴대폰 좌표로 나타낸 것이 중력 센서값이다.
        return GravityVector(x[2] * G, y[2] * G, n[2] * G)
    }
}
