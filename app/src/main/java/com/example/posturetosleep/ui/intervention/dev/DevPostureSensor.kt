package com.example.posturetosleep.ui.intervention.dev

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.BodyFrame
import com.example.posturetosleep.ui.intervention.PostureDeviation

/**
 * [개발자 모드 전용] 실제 센서로 판정값을 만든다. 센서는 A 담당이므로 실제 개입 흐름에서는 쓰지 않는다.
 * 통합 때는 이 파일과 시험 화면의 "실제 센서" 스위치를 빼고, A가 넘겨주는 값을 `onDeviation`에 넣는다.
 *
 * - 회전 벡터(TYPE_GAME_ROTATION_VECTOR, SENSOR_DELAY_GAME 약 50Hz)를 받는다. Manifest 권한이 필요 없다.
 * - [captureTarget]을 누른 순간 머리 방향과 목표 자세를 고정한다. 이때 휴대폰을 세로로, 위쪽이 머리 쪽을
 *   향하게 든다([BodyFrame]). 실제 흐름의 목표는 후보 자세의 대표 중력값이지만, 시험에서는 지금 자세를 목표로 쓴다.
 * - [equivalentDegrees]는 [PostureDeviation] 판정값(20 = 경계)이다.
 */
class DevPostureSensor(private val context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private var latest: DoubleArray? = null
    private var head: DoubleArray? = null
    private var target: GravityVector? = null

    val available: Boolean get() = sensor != null
    var running = false
        private set
    val hasTarget: Boolean get() = target != null

    fun start(): Boolean {
        val s = sensor ?: return false
        if (!running) running = manager?.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME) == true
        return running
    }

    fun stop() {
        if (running) manager?.unregisterListener(this)
        running = false
        latest = null
    }

    /** 지금 자세를 목표로, 지금 머리 방향을 기준으로 고정한다. 값이 없거나 거의 수직이면 false. */
    fun captureTarget(): Boolean {
        val r = latest ?: return false
        val h = BodyFrame.headAxis(r, displayRotation()) ?: return false
        val g = BodyFrame.virtualGravity(r, h) ?: return false
        head = h
        target = g
        return true
    }

    /** 최신 판정값. 센서값이나 목표가 없으면 null. */
    fun equivalentDegrees(): Double? = result()?.equivalentDegrees

    fun result(): PostureDeviation.Result? {
        val r = latest ?: return null
        val h = head ?: return null
        val goal = target ?: return null
        val current = BodyFrame.virtualGravity(r, h) ?: return null
        return PostureDeviation.compute(current, goal)
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        latest = DoubleArray(9) { matrix[it].toDouble() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun displayRotation(): Int =
        runCatching { context.display?.rotation }.getOrNull() ?: PostureDeviation.ROTATION_0
}
