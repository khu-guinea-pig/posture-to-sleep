package com.example.posturetosleep.sensing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.example.posturetosleep.core.GravityBedClassifier
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.location.GeofenceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 센서 수집을 백그라운드에서도 유지하는 포그라운드 서비스.
 *
 * 1초마다 최신 중력 값으로 침대 판정용 윈도우를 갱신해 [DeviceInputs]에 내보낸다. 화면이 꺼져도 CPU가
 * 잠들지 않게 부분 웨이크락을 잡는다(배터리 영향은 실기기로 확인). 이번 단계에서는 시작·중지를 사람이
 * 직접 하고, 샘플은 DB에 저장하지 않는다.
 */
class CollectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var hub: SensorHub? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var locationModeReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (hub == null) startCollecting()
        return START_STICKY
    }

    private fun startCollecting() {
        val sensorHub = SensorHub(this).also { hub = it }
        sensorHub.start()
        acquireWakeLock()
        startGeofenceSync()

        val startedAt = SystemClock.elapsedRealtime()
        val session = SamplingSession(GravityBedClassifier { SystemClock.elapsedRealtime() })
        val history = TickHistory()
        DeviceInputs.history.value = emptyList()
        DeviceInputs.diagnostics.value = CollectionDiagnostics(
            running = true,
            startedAtMs = startedAt,
            screenOn = sensorHub.screenOn.value,
            gravitySensorAvailable = sensorHub.gravitySensorAvailable,
            lightSensorAvailable = sensorHub.lightSensorAvailable
        )
        Log.i(TAG, "수집 시작 gravity=${sensorHub.gravitySensorAvailable} light=${sensorHub.lightSensorAvailable} " +
            "bedRule=${GravityBedClassifier.VERSION}")

        scope.launch {
            while (isActive) {
                val tickAt = SystemClock.elapsedRealtime()
                val result = session.onTick(sensorHub.gravity.value, tickAt)
                val stats = session.stats()
                val gravity = sensorHub.gravity.value?.takeIf { result.gravityFresh }?.value

                DeviceInputs.gravity.value = gravity
                DeviceInputs.bed.value = result.bed
                DeviceInputs.diagnostics.value = DeviceInputs.diagnostics.value.copy(
                    stats = stats,
                    illuminanceLux = sensorHub.illuminanceLux.value?.value,
                    screenOn = sensorHub.screenOn.value
                )

                history.add(
                    TickRecord(
                        atMs = tickAt,
                        gravity = gravity,
                        zMean = result.zMean,
                        bed = result.bed,
                        illuminanceLux = sensorHub.illuminanceLux.value?.value,
                        screenOn = sensorHub.screenOn.value,
                        gapMs = result.gapMs
                    )
                )
                DeviceInputs.history.value = history.snapshot()

                // 틱이 1초에서 크게 벗어나면(백그라운드에서 CPU가 잠들었을 때 등) 바로 알 수 있게 남긴다.
                val gap = result.gapMs
                if (gap != null && gap > SLOW_TICK_MS) {
                    Log.w(TAG, "틱 간격 ${gap}ms (screen=${if (sensorHub.screenOn.value) "on" else "off"})")
                }
                if (stats.ticks % LOG_EVERY_TICKS == 0L) {
                    Log.i(TAG, "tick=${stats.ticks} fresh=${stats.freshTicks} stale=${stats.staleTicks} " +
                        "maxGap=${stats.maxGapMs}ms window=${stats.windowFill} bed=${result.bed} " +
                        "screen=${if (sensorHub.screenOn.value) "on" else "off"} " +
                        "lux=${sensorHub.illuminanceLux.value?.value}")
                }
                delay((TICK_MS - (SystemClock.elapsedRealtime() - tickAt)).coerceAtLeast(0L))
            }
        }
    }

    /**
     * 수집이 시작될 때 지오펜스가 등록되어 있게 하고, 위치 서비스를 껐다 켜면 다시 등록한다. 위치를 끄면
     * 등록된 지오펜스가 지워지기 때문이다.
     */
    private fun startGeofenceSync() {
        val controller = GeofenceController(this, createLocalSettingsStore(this))
        scope.launch { controller.sync() }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val enabled = context.getSystemService(LocationManager::class.java).isLocationEnabled
                if (enabled) {
                    scope.launch { controller.sync(force = true) }
                } else {
                    // 위치가 꺼지면 지오펜스 이벤트가 오지 않는다. 오래된 HOME이 남지 않게 알 수 없음으로 돌린다.
                    DeviceInputs.home.value = HomeState.UNKNOWN
                    GeofenceController.markRegistrationLost()
                    Log.i(TAG, "위치 꺼짐: 집 안 여부 UNKNOWN")
                }
            }
        }
        locationModeReceiver = receiver
        val filter = IntentFilter(LocationManager.MODE_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }

    override fun onDestroy() {
        locationModeReceiver?.let { unregisterReceiver(it) }
        locationModeReceiver = null
        scope.cancel()
        hub?.stop()
        hub = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        DeviceInputs.clearSensed()
        DeviceInputs.diagnostics.value = DeviceInputs.diagnostics.value.copy(running = false)
        Log.i(TAG, "수집 중지")
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:collect").apply {
            setReferenceCounted(false)
            // 서비스를 멈추지 못하는 사고에 대비한 안전 제한 시간
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "센서 수집", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("자세 센서 수집 중")
            .setContentText("취침 전 자세 실험을 위해 센서를 읽고 있습니다")
            .setOngoing(true)
            .build()

    companion object {
        const val TAG = "PTS"
        private const val CHANNEL_ID = "collection"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1_000L
        private const val SLOW_TICK_MS = 2_000L
        private const val LOG_EVERY_TICKS = 10L
        private const val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, CollectionService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CollectionService::class.java))
        }
    }
}
