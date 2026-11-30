package com.example.posturetosleep.sensing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.example.posturetosleep.core.GravityVector
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 기기 센서(중력, 조도)와 화면 켜짐·꺼짐을 읽어 최신 값을 보관하는 안드로이드 어댑터.
 * 판단 로직은 넣지 않는다. 중력 센서가 없으면 가속도계 값을 저역 통과 필터로 걸러 중력 대신 쓴다([LowPassGravityFilter]).
 * 둘 다 없으면 gravity는 계속 null이고, 조도 센서가 없으면 조도는 null이다.
 */
class SensorHub(context: Context) {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(SensorManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    private val gravitySensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val accelerometerFilter = LowPassGravityFilter()
    private val lightSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)

    val gravitySensorAvailable: Boolean get() = gravitySensor != null

    /** 중력 센서가 없어 가속도계 추정값을 쓰는 중이다. */
    val gravityFromAccelerometer: Boolean get() = gravitySensor?.type == Sensor.TYPE_ACCELEROMETER

    /** 중력 센서는 있는데 값을 받는 리스너 등록에 실패했다. */
    var gravityRegistrationFailed = false
        private set
    val lightSensorAvailable: Boolean get() = lightSensor != null

    val gravity = MutableStateFlow<Timed<GravityVector>?>(null)
    val illuminanceLux = MutableStateFlow<Timed<Float>?>(null)
    val screenOn = MutableStateFlow(powerManager.isInteractive)

    private var started = false

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = SystemClock.elapsedRealtime()
            when (event.sensor.type) {
                // 단위 m/s², 기기 축 기준 원시 값
                Sensor.TYPE_GRAVITY ->
                    gravity.value = Timed(GravityVector(
                        event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble()
                    ), now)
                Sensor.TYPE_ACCELEROMETER ->
                    gravity.value = Timed(accelerometerFilter.update(
                        event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble(),
                        event.timestamp
                    ), now)
                Sensor.TYPE_LIGHT -> illuminanceLux.value = Timed(event.values[0], now)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> screenOn.value = true
                Intent.ACTION_SCREEN_OFF -> screenOn.value = false
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        screenOn.value = powerManager.isInteractive
        gravityRegistrationFailed = gravitySensor != null &&
            !sensorManager.registerListener(sensorListener, gravitySensor, SensorManager.SENSOR_DELAY_NORMAL)
        lightSensor?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(screenReceiver, filter)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        sensorManager.unregisterListener(sensorListener)
        appContext.unregisterReceiver(screenReceiver)
        gravity.value = null
        accelerometerFilter.reset()
        illuminanceLux.value = null
    }
}
