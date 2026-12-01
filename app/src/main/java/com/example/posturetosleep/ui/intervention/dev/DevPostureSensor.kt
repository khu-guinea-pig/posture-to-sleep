package com.example.posturetosleep.ui.intervention.dev

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.PostureDeviation
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.intervention.PostureJudge
import com.example.posturetosleep.ui.intervention.TargetSource
import com.example.posturetosleep.ui.intervention.VirtualRotationTracker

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
 * - [likeRealIntervention] = true(12-01, 개입 흐름 시험): 실제 개입과 같은 입력을 만든다. A의 수집 서비스처럼
 *   중력 센서(TYPE_GRAVITY)의 최신 값을 **1초에 한 번** 새 값으로 넘기고(그 사이에는 같은 객체), 회전 행렬은 넣지 않으며,
 *   화면 회전은 기기 기본 화면(DEFAULT_DISPLAY) 값을 쓴다(`AppCoreInterventionSource`와 같음). 중력 센서가 없으면 회전 벡터로 구한다.
 */
class DevPostureSensor(
    private val context: Context,
    val judge: PostureJudge = PostureJudge(),
    private val likeRealIntervention: Boolean = false,
    /** [12-01 시험] true면 화면 회전 대신 중력으로 고른 가상 회전([VirtualRotationTracker])을 넣는다([likeRealIntervention]일 때만). */
    private val useVirtualRotation: () -> Boolean = { false }
) : SensorEventListener {
    /** 새 센서값마다 갱신하는 가상 회전(켜지 않아도 기록·비교용으로 계산한다). */
    val virtual = VirtualRotationTracker()
    /** 마지막 입력을 만들 때의 시스템 화면 회전. */
    var lastSystemRotation: Int = 0
        private set
    private val manager = context.getSystemService(SensorManager::class.java)
    private val gravitySensor: Sensor? = if (likeRealIntervention) manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) else null
    private val sensor: Sensor? = gravitySensor ?: manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private var latest: DoubleArray? = null
    private var latestGravity: GravityVector? = null
    /** [likeRealIntervention]: 마지막으로 넘긴 입력과 그 시각(1초마다 새 객체). */
    private var tickInput: PostureInput? = null
    private var tickAtMs = 0L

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
        latestGravity = null
        tickInput = null
    }

    /** 지금 센서 입력. 센서값이 아직 없으면 null. */
    fun input(): PostureInput? {
        if (!likeRealIntervention) return latest?.let { PostureInput(PostureJudge.gravityFromRotation(it), it, displayRotation()) }
        val now = SystemClock.elapsedRealtime()
        val previous = tickInput
        if (previous != null && now - tickAtMs < REAL_TICK_MS) return previous // 같은 객체 = 새 값 아님(A의 1초 틱과 같게)
        val g = latestGravity ?: latest?.let { PostureJudge.gravityFromRotation(it) } ?: return previous
        tickAtMs = now
        lastSystemRotation = displayRotation()
        val v = virtual.update(g)
        return PostureInput(g, null, if (useVirtualRotation()) v else lastSystemRotation).also { tickInput = it }
    }

    /** 지금 자세를 시험 목표로, 지금 머리 방향을 기준으로 고정한다. 값이 없으면 false. */
    fun captureTarget(): Boolean = input()?.let { judge.captureCurrentAsTarget(it) } == true

    /** 최신 판정값. 센서값이나 목표가 없으면 null. */
    fun equivalentDegrees(): Double? = result()?.equivalentDegrees

    fun result(): PostureDeviation.Result? = input()?.let { judge.judge(it) }?.result

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GRAVITY) {
            latestGravity = GravityVector(event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble())
            return
        }
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        latest = DoubleArray(9) { matrix[it].toDouble() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun displayRotation(): Int = runCatching {
        if (likeRealIntervention) context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        else context.display?.rotation
    }.getOrNull() ?: PostureDeviation.ROTATION_0

    private companion object {
        /** A 수집 서비스의 틱 간격(1초). 실제 개입의 `AppState.gravity`가 바뀌는 주기. */
        const val REAL_TICK_MS = 1_000L
    }
}
