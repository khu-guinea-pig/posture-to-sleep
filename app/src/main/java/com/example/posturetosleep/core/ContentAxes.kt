package com.example.posturetosleep.core

/**
 * 기기 축 중력을 "화면 내용 축"으로 돌린다. 순수 로직이다.
 *
 * 화면 내용 축은 보이는 내용의 오른쪽이 +x, 위쪽이 +y, 화면 밖이 +z다. 같은 몸 자세에서 휴대폰을 세로로 들든
 * 가로로 들든(화면이 따라 돌면) 같은 값이 된다. 회전은 z축 기준 90° 단위라 z와 크기는 바뀌지 않고, 회전 값만 있으면
 * 기기 축 값으로 되돌릴 수 있다.
 *
 * 저장하는 샘플(A)과 목표 자세 판정(B)이 같은 함수를 써서 후보의 대표 벡터와 현재 자세를 같은 축에서 비교한다.
 */
object ContentAxes {
    // android.view.Surface.ROTATION_* 와 같은 값. 순수 로직으로 두려고 직접 적는다.
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    /** 기기 축 → 화면 내용 축. [rotation]은 Surface.ROTATION_* 값(0~3)이며, 그 밖의 값이면 그대로 돌려준다. */
    fun fromDevice(g: GravityVector, rotation: Int): GravityVector = when (rotation) {
        ROTATION_90 -> GravityVector(-g.y, g.x, g.z)
        ROTATION_180 -> GravityVector(-g.x, -g.y, g.z)
        ROTATION_270 -> GravityVector(g.y, -g.x, g.z)
        else -> g
    }
}
