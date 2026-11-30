package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.GravityVector

/**
 * 중력 센서(TYPE_GRAVITY)가 없는 기기에서 가속도계 값을 저역 통과 필터로 걸러 중력 벡터를 추정한다.
 * Android 문서의 방식을 따르되, 이벤트 간격이 기기마다 달라서 alpha = tau / (tau + dt)를 매번 계산한다.
 * https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion#sensors-motion-accel
 */
class LowPassGravityFilter(private val tauSec: Double = TAU_SEC) {
    private var last: GravityVector? = null
    private var lastTimestampNs = 0L

    /** [timestampNs]는 SensorEvent.timestamp. 첫 값은 그대로 쓴다. */
    fun update(x: Double, y: Double, z: Double, timestampNs: Long): GravityVector {
        val prev = last
        val next = if (prev == null) {
            GravityVector(x, y, z)
        } else {
            val dt = ((timestampNs - lastTimestampNs) / 1e9).coerceAtLeast(0.0)
            val a = tauSec / (tauSec + dt)
            GravityVector(a * prev.x + (1 - a) * x, a * prev.y + (1 - a) * y, a * prev.z + (1 - a) * z)
        }
        last = next
        lastTimestampNs = timestampNs
        return next
    }

    fun reset() {
        last = null
    }

    companion object {
        /** 저역 통과 시간 상수(초). 1초 간격 샘플보다 짧아서 자세 변화는 따라가고 손떨림·진동은 줄인다. */
        const val TAU_SEC = 0.8
    }
}
