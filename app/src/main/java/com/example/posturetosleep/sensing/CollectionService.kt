package com.example.posturetosleep.sensing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.GravityBedClassifier
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.ScreenOffTimer
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.SystemAppClock
import com.example.posturetosleep.core.UuidIdGenerator
import com.example.posturetosleep.data.PhaseSync
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.location.GeofenceController
import com.example.posturetosleep.notification.ConfirmationNotificationController
import com.example.posturetosleep.notification.ConfirmationNotifier
import com.example.posturetosleep.recording.GateDecision
import com.example.posturetosleep.recording.RecorderSettings
import com.example.posturetosleep.recording.RoomEventSink
import com.example.posturetosleep.recording.RoomSampleSink
import com.example.posturetosleep.recording.SampleRecorder
import com.example.posturetosleep.recording.SensorProblem
import com.example.posturetosleep.recording.SessionInfo
import com.example.posturetosleep.recording.SensorProblemDetector
import com.example.posturetosleep.recording.TickInput
import com.example.posturetosleep.trigger.TriggerEvaluator
import com.example.posturetosleep.trigger.TriggerInput
import com.example.posturetosleep.ui.session.InterventionRuntime
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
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
 * 잠들지 않게 부분 웨이크락을 잡는다(배터리 영향은 실기기로 확인).
 *
 * 시작 방식은 두 가지다. 알람([ServiceAlarms])이 취침 30분 전에 시작한 서비스는 [EXTRA_AUTO_START]가 붙어
 * 있어 기상 시각의 종료 알람이 멈춘다. 디버그 화면·adb로 사람이 직접 시작한 서비스는 자동으로 멈추지 않는다.
 */
class CollectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var hub: SensorHub? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var locationModeReceiver: BroadcastReceiver? = null
    private val confirmationNotifier by lazy { ConfirmationNotifier(this) }
    private val confirmationNotifications by lazy { ConfirmationNotificationController(confirmationNotifier) }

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
        // 알람 시작 표시: 새로 시작할 때만 intent를 따르고, 이미 수집 중이면 수동 시작만 표시를 지운다
        // (수동으로 켠 서비스를 알람 시작이 덮어써 기상 때 멈추게 되면 안 된다). intent가 null이면 시스템이
        // 되살린 것이라 이전 표시를 그대로 둔다.
        if (intent != null) {
            val auto = intent.getBooleanExtra(EXTRA_AUTO_START, false)
            if (hub == null) AlarmStateStore.setAutoStarted(this, auto)
            else if (!auto) AlarmStateStore.setAutoStarted(this, false)
        }
        if (hub == null) startCollecting()
        return START_STICKY
    }

    private fun startCollecting() {
        val sensorHub = SensorHub(this).also { hub = it }
        sensorHub.start()
        acquireWakeLock()
        startGeofenceSync()
        // [B 연결 12-02] 수집 중에는 앱 화면이 닫혀도 B의 개입(자세 판단·흑백·가림·3D 안내)을 이어 간다.
        InterventionRuntime.onCollectionService(this, running = true)

        // 저장 조건에 쓰는 값들: 참여자 설정(DataStore)과 서버 실험 단계의 로컬 캐시(Room)
        val db = AppDatabase.getInstance(this)
        val recorder = SampleRecorder(
            RoomSampleSink(db.sensorSampleDao()), RoomEventSink(db.eventDao()), UuidIdGenerator, SystemAppClock
        )
        val recorderSettings = MutableStateFlow(RecorderSettings())
        scope.launch {
            createLocalSettingsStore(this@CollectionService).settings.collect {
                recorderSettings.value = RecorderSettings(it.participantId, it.targetBedtime, it.wakeTime)
            }
        }
        scope.launch { db.phaseCacheDao().observe().collect { DeviceInputs.phase.value = it?.phase } }
        scope.launch { PhaseSync.refreshPeriodically(this@CollectionService) } // 서버 단계 조회: 시작 직후와 30분마다
        var lastSampleGate: GateDecision? = null
        val problemDetector = SensorProblemDetector()
        var lastSensorProblem: SensorProblem? = null
        val triggerEvaluator = TriggerEvaluator()
        var lastTriggerSatisfied = false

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
        Log.i(TAG, "수집 시작 gravity=${sensorHub.gravitySensorAvailable} accelFallback=${sensorHub.gravityFromAccelerometer} light=${sensorHub.lightSensorAvailable} " +
            "bedRule=${GravityBedClassifier.VERSION}")

        scope.launch {
            // 저장된 세션 복구가 끝난 AppCore를 받는다. 서비스와 화면(B)이 같은 인스턴스를 쓴다.
            val core = AppCoreProvider.getStarted(this@CollectionService)
            val screenOffTimer = ScreenOffTimer()

            // AppCore의 세션 상태·ID를 샘플 저장기에 흘려 보낸다. 첫 틱 전에 현재 값을 먼저 넣어 둔다.
            DeviceInputs.session.value = core.state.value.toSessionInfo()
            launch {
                core.state.map { it.toSessionInfo() }.distinctUntilChanged()
                    .collect { DeviceInputs.session.value = it }
            }
            // 확인 상태인데 앱이 백그라운드이면 알림으로 알린다(로직은 notification 패키지)
            confirmationNotifications.start(this, core.state.map { it.session }.distinctUntilChanged(), core::expireConfirmation)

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

                val trigger = triggerEvaluator.onTick(
                    TriggerInput(
                        nowMs = tickAt,
                        phase = DeviceInputs.phase.value,
                        localTime = LocalTime.now(),
                        bedtime = recorderSettings.value.bedtime,
                        wakeTime = recorderSettings.value.wakeTime,
                        home = DeviceInputs.home.value,
                        bed = result.bed,
                        screenOn = sensorHub.screenOn.value,
                        illuminanceLux = sensorHub.illuminanceLux.value?.value
                    )
                )
                DeviceInputs.triggerStatus.value = trigger
                DeviceInputs.triggerSatisfied.value = DeviceInputs.triggerOverride.value ?: trigger.satisfied
                if (trigger.satisfied != lastTriggerSatisfied) {
                    lastTriggerSatisfied = trigger.satisfied
                    Log.i(TAG, if (trigger.satisfied) "트리거 충족" else "트리거 해제: ${trigger.blocked?.label}")
                }

                // 세션 쪽 주기 작업. 실패가 수집 루프를 멈추지 않게 하고 다음 틱에 다시 시도한다.
                try {
                    // 개입 중 화면이 30분 연속 꺼지면 세션을 종료한다(일시정지·재개 때는 0부터 다시 잰다).
                    val active = core.state.value.session == SessionState.ACTIVE
                    if (screenOffTimer.onTick(tickAt, sensorHub.screenOn.value, active)) {
                        core.closeByScreenOffTimeout()
                    }
                    // 거절 후 대기 시간이 지나는 것처럼 입력이 안 바뀌어도 트리거가 다시 평가되게 한다.
                    core.evaluateTrigger()
                    // 새 취침 구간이 시작되면 이전 구간의 당일 취소·종료를 비운다.
                    core.refreshDay()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "세션 주기 작업 실패: ${e.javaClass.simpleName}")
                }

                try {
                    val status = recorder.onTick(
                        TickInput(
                            nowMs = tickAt,
                            gravity = gravity,
                            illuminanceLux = sensorHub.illuminanceLux.value?.value,
                            bed = result.bed,
                            screenOn = sensorHub.screenOn.value,
                            phase = DeviceInputs.phase.value,
                            home = DeviceInputs.home.value,
                            settings = recorderSettings.value,
                            localTime = LocalTime.now(),
                            session = DeviceInputs.session.value,
                            sensorProblem = problemDetector.onTick(
                                gravitySensorAvailable = sensorHub.gravitySensorAvailable,
                                listenerRegistrationFailed = sensorHub.gravityRegistrationFailed,
                                gravityFresh = result.gravityFresh
                            ),
                            displayRotation = displayRotation()
                        )
                    )
                    DeviceInputs.recorderStatus.value = status
                    if (status.sensorProblem != lastSensorProblem) {
                        lastSensorProblem = status.sensorProblem
                        Log.i(TAG, "중력 센서 상태: ${status.sensorProblem ?: "정상"}")
                    }
                    if (status.sampleGate != lastSampleGate) {
                        lastSampleGate = status.sampleGate
                        Log.i(TAG, if (status.sampleGate.allowed) "샘플 저장 조건 충족" else
                            "샘플 저장 안 함: ${status.sampleGate.reason?.label}")
                    }
                } catch (e: Exception) {
                    // 저장 실패가 수집 루프를 멈추지 않게 한다. 다음 틱에 다시 시도한다.
                    Log.w(TAG, "샘플 저장 실패: ${e.javaClass.simpleName}")
                }

                // 틱이 1초에서 크게 벗어나면(백그라운드에서 CPU가 잠들었을 때 등) 바로 알 수 있게 남긴다.
                val gap = result.gapMs
                if (gap != null && gap > SLOW_TICK_MS) {
                    Log.w(TAG, "틱 간격 ${gap}ms (screen=${if (sensorHub.screenOn.value) "on" else "off"})")
                }
                if (stats.ticks % LOG_EVERY_TICKS == 0L) {
                    Log.i(TAG, "tick=${stats.ticks} fresh=${stats.freshTicks} stale=${stats.staleTicks} " +
                        "maxGap=${stats.maxGapMs}ms window=${stats.windowFill} bed=${result.bed} " +
                        "screen=${if (sensorHub.screenOn.value) "on" else "off"} " +
                        "lux=${sensorHub.illuminanceLux.value?.value} " +
                        "saved=${DeviceInputs.recorderStatus.value.savedSamples}/${DeviceInputs.recorderStatus.value.savedEvents} " +
                        "held=${DeviceInputs.recorderStatus.value.heldSamples} " +
                        "trigger=${trigger.accumulatedMs / 1000}s/${trigger.blocked?.name ?: "OK"}")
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
        // [B 연결 12-02] 앱 화면도 없으면 B의 개입 실행기가 효과를 내리고 멈춘다.
        InterventionRuntime.onCollectionService(this, running = false)
        locationModeReceiver?.let { unregisterReceiver(it) }
        locationModeReceiver = null
        scope.cancel()
        confirmationNotifier.cancel()
        hub?.stop()
        hub = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        AlarmStateStore.setAutoStarted(this, false)
        DeviceInputs.clearSensed()
        DeviceInputs.session.value = null
        DeviceInputs.diagnostics.value = DeviceInputs.diagnostics.value.copy(running = false)
        Log.i(TAG, "수집 중지")
        super.onDestroy()
    }

    /**
     * 기기 화면 전체의 회전(Surface.ROTATION_* 0~3). 우리 앱이 아니라 지금 보이는 앱의 방향이다.
     * 읽지 못하면 null이고, 그 샘플은 중력을 보정하지 않고 저장한다.
     */
    private fun displayRotation(): Int? =
        getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation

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

    private fun buildNotification(): Notification {
        // [B 12-02] 알림을 누르면 앱 화면(MainActivity)을 연다. 개입 중 일시정지·오늘 취소는 앱 안에서 한다.
        // 확인 알림과 같이 B 클래스를 import하지 않고 이름으로 연다(debug 빌드의 런처가 둘이라 명시).
        val open = Intent().setClassName(this, MAIN_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(
            this, OPEN_APP_REQUEST, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("자세 센서 수집 중")
            .setContentText("취침 전 자세 실험을 위해 센서를 읽고 있습니다")
            .setContentIntent(tap)
            .setOngoing(true)
            .build()
    }

    private fun AppState.toSessionInfo() = SessionInfo(session, sessionId)

    companion object {
        const val TAG = "PTS"
        private const val CHANNEL_ID = "collection"
        private const val NOTIFICATION_ID = 1
        /** 알림을 누르면 열 앱 화면(B). */
        private const val MAIN_ACTIVITY = "com.example.posturetosleep.ui.MainActivity"
        /** 확인 알림(0)과 겹치지 않는 PendingIntent 요청 번호. */
        private const val OPEN_APP_REQUEST = 1
        private const val TICK_MS = 1_000L
        private const val SLOW_TICK_MS = 2_000L
        private const val LOG_EVERY_TICKS = 10L
        private const val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        /** 알람이 서비스를 시작했음을 알리는 extra. 이 서비스만 기상 시각에 자동으로 멈춘다. */
        const val EXTRA_AUTO_START = "auto_start"

        fun start(context: Context, auto: Boolean = false) {
            context.startForegroundService(
                Intent(context, CollectionService::class.java).putExtra(EXTRA_AUTO_START, auto)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CollectionService::class.java))
        }
    }
}
