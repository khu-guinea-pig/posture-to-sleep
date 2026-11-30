package com.example.posturetosleep.ui.intervention.dev

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.example.posturetosleep.ui.intervention.PostureDeviation
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.intervention.PostureJudge
import com.example.posturetosleep.ui.intervention.TargetSource

/**
 * [개발자 모드 전용] 실제 센서 입력. 센서는 A 담당이므로 실제 개입 흐름에서는 쓰지 않는다.
 * 실제 앱에서는 A가 넘겨주는 값으로 같은 [PostureInput]을 만들어 [com.example.posturetosleep.ui.intervention.InterventionPresenter.onPosture]에 넣는다.
 *
 * - 회전 벡터(TYPE_GAME_ROTATION_VECTOR, SENSOR_DELAY_GAME 약 50Hz)를 받는다. Manifest 권한이 필요 없다.
 *   중력값은 회전 행렬에서 구한다([PostureJudge.gravityFromRotation]).
 * - 판정은 [judge]가 한다(11-29: 높은 베개 대응, 머리 방향 3D). 개입 흐름 시험 화면은 presenter와 같은 판정기를 넘긴다.
 * - [captureTarget]: 지금 자세를 **시험 목표**([TargetSource.DEV_SENSOR_CAPTURE])로 저장하고 머리 방향을 고정한다.
 *   실제 흐름의 목표는 후보 자세의 대표 중력값([TargetSource.CANDIDATE])이다.
 * - [equivalentDegrees]는 [PostureDeviation] 판정값(20 = 경계)이다.
 */
class DevPostureSensor(
    private val context: Context,
    val judge: PostureJudge = PostureJudge()
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private var latest: DoubleArray? = null

    val available: Boolean get() = sensor != null
    var running = false
        private set
    /** 시험 목표나 후보 목표가 정해져 있으면 true. */
    val hasTarget: Boolean get() = judge.target != null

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

    /** 지금 센서 입력. 센서값이 아직 없으면 null. */
    fun input(): PostureInput? = latest?.let { PostureInput(PostureJudge.gravityFromRotation(it), it, displayRotation()) }

    /** 지금 자세를 시험 목표로, 지금 머리 방향을 기준으로 고정한다. 값이 없으면 false. */
    fun captureTarget(): Boolean = input()?.let { judge.captureCurrentAsTarget(it) } == true

    /** 최신 판정값. 센서값이나 목표가 없으면 null. */
    fun equivalentDegrees(): Double? = result()?.equivalentDegrees

    fun result(): PostureDeviation.Result? = input()?.let { judge.judge(it) }?.result

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        latest = DoubleArray(9) { matrix[it].toDouble() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun displayRotation(): Int =
        runCatching { context.display?.rotation }.getOrNull() ?: PostureDeviation.ROTATION_0
}
