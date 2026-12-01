package com.example.posturetosleep.debug

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.work.ExistingWorkPolicy
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.notification.ConfirmationRecheck
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.notification.ConfirmationNotifier
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.HomeLocation
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.SyncStatus
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.sync.SyncScheduler
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.location.GeofenceController
import com.example.posturetosleep.location.HomeGeofenceRules
import com.example.posturetosleep.location.await
import com.example.posturetosleep.sensing.AlarmStateStore
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.DeviceInputs
import com.example.posturetosleep.sensing.ServiceAlarms
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * 센서 수집과 지오펜스 상태를 폰에서 눈으로 확인하는 임시 화면(debug 빌드 전용). 사용자용 화면이 아니다.
 *
 * adb로도 조작할 수 있다. 예) adb shell am start -n com.example.posturetosleep/com.example.posturetosleep.debug.DebugActivity <옵션>
 *   --ez start true    수집 시작
 *   --ez stop true     수집 중지
 *   --es home here     현재 위치를 집으로 설정
 *   --es home other    현재 위치에서 약 1km 떨어진 곳을 집으로 설정
 *   --es home clear    집 해제
 *   --ei alarm_start_min N --ei alarm_end_min M
 *                      지금부터 N분 뒤에 켜지고 M분 뒤에 꺼지는 임시 취침 구간을 만들어 서비스 알람을 예약
 *                      (참여자 ID·측정 단계도 설정. 알람이 시작한 서비스만 M분 뒤에 자동으로 멈춘다)
 *   --ez sync_now true 서버 동기화(SyncWorker)를 즉시 한 번 예약
 *   --el measurement_started_hours_ago N
 *                      measurementStartedAt을 N시간 전으로 저장(168이면 7일 경과 시험)
 *   --el confirm_recheck_seconds N
 *                      확인 알림 재확인 간격을 N초로 줄인다(0이면 기본 10분으로 되돌림)
 *   --es trigger_override on|off|auto
 *                      트리거 충족을 강제로 켜기/끄기/정상 판정으로 되돌리기(수집 서비스가 돌아야 반영)
 *   --ez select_target true
 *                      시험용 목표 자세(후보 c-debug)를 넣는다(참여자 ID가 있어야 저장됨)
 *
 * 주의: 서버 주소·키가 주입된 빌드(gradle.properties 설정)에서는 "지금 동기화"와 sync_now가 로컬 샘플·이벤트를
 * 실제 서버로 올린다. 시험용 참여자 ID와 서버 담당자(C)와의 합의 없이 누르지 않는다. 주소·키가 없으면 요청 없이 끝난다.
 */
class DebugActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var statusView: TextView
    private lateinit var graphView: GraphView
    private lateinit var settings: LocalSettingsStore
    private lateinit var geofence: GeofenceController

    // 걸어다니며 반경을 확인하기 위한 현재 거리. 화면이 보일 때만 위치를 2초마다 받는다.
    private var home: HomeLocation? = null
    private var currentDistanceM: Int? = null
    private var locationCallback: LocationCallback? = null

    // 저장된 샘플·이벤트 수와 최근 이벤트. DB를 읽어야 해서 1초마다 따로 갱신한다.
    private var dbSampleCount = 0
    private var dbEventCount = 0
    private var sampleSync = SyncCounts(0, 0, 0)
    private var eventSync = SyncCounts(0, 0, 0)
    private var measurementStartedAt: String? = null
    private var latestEvents: List<EventEntity> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = createLocalSettingsStore(this)
        geofence = GeofenceController(this, settings)

        val density = resources.displayMetrics.density
        val padding = (16 * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        root.addView(buttonRow(
            "수집 시작" to { startCollecting() },
            "수집 중지" to { CollectionService.stop(this) }
        ))
        root.addView(buttonRow(
            "여기를 집으로" to { setHome(HomeTarget.HERE) },
            "1km 밖을 집으로" to { setHome(HomeTarget.OTHER) },
            "집 해제" to { setHome(HomeTarget.CLEAR) }
        ))
        root.addView(buttonRow(
            "위치 권한" to { requestLocationPermissions() },
            "앱 설정 열기" to { openAppSettings() }
        ))
        root.addView(buttonRow(
            "테스트 설정" to {
                scope.launch {
                    DebugTestSetup.applyTestSettings(this@DebugActivity)
                    toast("참여자 ID, 취침 구간(지금 포함), 측정 단계를 설정했습니다")
                }
            },
            "단계 전환" to { scope.launch { DebugTestSetup.cyclePhase(this@DebugActivity) } },
            "DB 비우기" to { scope.launch { DebugTestSetup.clearDb(this@DebugActivity) } }
        ))
        root.addView(buttonRow(
            "지금 동기화(실서버 가능)" to {
                SyncScheduler.syncNow(this, ExistingWorkPolicy.REPLACE)
                toast("동기화를 예약했습니다(네트워크 연결 시 실행)")
            },
            "측정 시작 168시간 전" to { setMeasurementStartedHoursAgo(168) },
            "확인 알림 시험" to { showConfirmationNotification() }
        ))
        root.addView(buttonRow(
            "목표 자세 넣기" to { selectDebugTarget() },
            "재확인 15초" to { setRecheckSeconds(15) },
            "재확인 기본" to { setRecheckSeconds(0) }
        ))
        root.addView(buttonRow(
            "트리거 강제 켬" to { DeviceInputs.triggerOverride.value = true },
            "트리거 강제 끔" to { DeviceInputs.triggerOverride.value = false },
            "트리거 정상" to { DeviceInputs.triggerOverride.value = null }
        ))
        root.addView(buttonRow(
            "알람 시험 2분/5분" to { startTempWindow(2, 5) },
            "알람 시험 1분/3분" to { startTempWindow(1, 3) }
        ))

        graphView = GraphView(this)
        statusView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(
            graphView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (GRAPH_HEIGHT_DP * density).toInt())
        )
        content.addView(statusView)
        root.addView(ScrollView(this).apply { addView(content) })
        setContentView(root)

        handleIntent(intent)
    }

    private fun buttonRow(vararg buttons: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((label, action) in buttons) {
            addView(Button(this@DebugActivity).apply {
                text = label
                textSize = 12f
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_START, false)) startCollecting()
        if (intent.getBooleanExtra(EXTRA_STOP, false)) CollectionService.stop(this)
        if (intent.getBooleanExtra(EXTRA_CONFIRM_NOTIFICATION, false)) showConfirmationNotification()
        (intent.extras?.get(EXTRA_CONFIRM_RECHECK_SECONDS) as? Number)?.let { setRecheckSeconds(it.toLong()) }
        when (intent.getStringExtra(EXTRA_TRIGGER_OVERRIDE)) {
            "on" -> DeviceInputs.triggerOverride.value = true
            "off" -> DeviceInputs.triggerOverride.value = false
            "auto" -> DeviceInputs.triggerOverride.value = null
        }
        if (intent.getBooleanExtra(EXTRA_SELECT_TARGET, false)) selectDebugTarget()
        if (intent.getBooleanExtra(EXTRA_TEST_SETUP, false)) {
            scope.launch { DebugTestSetup.applyTestSettings(this@DebugActivity) }
        }
        if (intent.getBooleanExtra(EXTRA_SYNC_NOW, false)) SyncScheduler.syncNow(this, ExistingWorkPolicy.REPLACE)
        (intent.extras?.get(EXTRA_MEASUREMENT_STARTED_HOURS_AGO) as? Number)?.let { setMeasurementStartedHoursAgo(it.toLong()) }
        val alarmStart = intent.getIntExtra(EXTRA_ALARM_START_MIN, 0)
        val alarmEnd = intent.getIntExtra(EXTRA_ALARM_END_MIN, 0)
        if (alarmStart > 0 || alarmEnd > 0) startTempWindow(alarmStart, alarmEnd)
        if (intent.getBooleanExtra(EXTRA_CLEAR_DB, false)) {
            scope.launch { DebugTestSetup.clearDb(this@DebugActivity) }
        }
        intent.getStringExtra(EXTRA_PHASE)?.let { name ->
            scope.launch {
                DebugTestSetup.setPhase(this@DebugActivity, ExperimentPhase.values().firstOrNull { it.name == name })
            }
        }
        when (intent.getStringExtra(EXTRA_HOME)) {
            "here" -> setHome(HomeTarget.HERE)
            "other" -> setHome(HomeTarget.OTHER)
            "clear" -> setHome(HomeTarget.CLEAR)
        }
    }

    private fun setMeasurementStartedHoursAgo(hours: Long) {
        scope.launch {
            val at = UtcTime.format(Instant.now().minus(Duration.ofHours(hours)))
            settings.update { it.copy(measurementStartedAt = at) }
            toast("measurementStartedAt = $at")
        }
    }

    private fun startTempWindow(startInMin: Int, endInMin: Int) {
        if (startInMin < 1 || endInMin <= startInMin) {
            toast("alarm_start_min은 1 이상, alarm_end_min은 그보다 커야 합니다")
            return
        }
        // 알람이 서비스를 시작할 때 알림이 보이도록 권한을 미리 받아 둔다
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        scope.launch {
            DebugTestSetup.applyTempWindow(this@DebugActivity, startInMin, endInMin)
            toast("${startInMin}분 뒤 시작, ${endInMin}분 뒤 종료로 알람을 예약했습니다")
        }
    }

    private fun startCollecting() {
        // Android 13 이상은 포그라운드 서비스 알림을 보이려면 알림 권한이 필요하다. 거부해도 수집은 시작한다.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        CollectionService.start(this)
    }

    // ---- 집 위치와 지오펜스 ----

    private enum class HomeTarget { HERE, OTHER, CLEAR }

    private fun setHome(target: HomeTarget) {
        scope.launch {
            if (target == HomeTarget.CLEAR) {
                settings.update { it.copy(homeLocation = null) }
                geofence.sync()
                return@launch
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                toast("먼저 위치 권한을 허용해 주세요")
                return@launch
            }
            val here = currentLocation()
            if (here == null) {
                toast("현재 위치를 가져오지 못했습니다(위치 서비스 확인)")
                return@launch
            }
            // 위도 0.009도는 약 1km. 같은 자리에서 AWAY를 확인하려고 일부러 떨어진 곳을 집으로 둔다.
            val latitude = if (target == HomeTarget.OTHER) here.latitude + OFFSET_1KM_DEGREES else here.latitude
            settings.update { it.copy(homeLocation = HomeLocation(latitude, here.longitude)) }
            geofence.sync()
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun currentLocation() = try {
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
            .await()
    } catch (e: Exception) {
        null
    }

    private fun requestLocationPermissions() {
        when {
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    REQ_LOCATION
                )
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                // Android 11 이상에서는 이 요청이 시스템 설정 화면("항상 허용")으로 연결된다.
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BACKGROUND)
            else -> toast("위치 권한이 모두 허용되어 있습니다")
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        scope.launch { geofence.sync() }
    }

    /** 상태 머신을 거치지 않고 확인 알림(채널·문구·탭 시 앱 열림)만 시험한다. 앱이 보이는 중이어도 띄운다. */
    private fun showConfirmationNotification() {
        if (!ConfirmationNotifier(this).show()) toast("알림을 띄우지 못했습니다(앱 알림 또는 '개입 확인' 채널이 꺼져 있음)")
    }

    /** 재확인 간격을 [seconds]초로 덮어쓴다. 0 이하면 기본값(10분)으로 되돌린다. */
    private fun setRecheckSeconds(seconds: Long) {
        ConfirmationRecheck.overrideMs = if (seconds > 0) seconds * 1000 else null
        toast("재확인 간격: ${ConfirmationRecheck.intervalMs / 1000}초")
    }

    /** 확인 상태를 만들 수 있게 시험용 목표 자세를 AppCore에 넣는다(참여자 ID가 없으면 무시된다). */
    private fun selectDebugTarget() {
        scope.launch {
            AppCoreProvider.get(this@DebugActivity)
                .dispatch(AppCommand.CandidateSelected("c-debug", GravityVector(0.0, 0.0, 9.8)))
            toast("목표 자세 c-debug를 넣었습니다")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    // ---- 화면 갱신 ----

    override fun onStart() {
        super.onStart()
        scope.launch { geofence.sync() } // 설정 화면에서 권한을 바꾸고 돌아온 경우를 반영한다
        scope.launch {
            settings.settings.collect {
                home = it.homeLocation
                measurementStartedAt = it.measurementStartedAt
            }
        }
        startDistanceUpdates()
        scope.launch {
            val db = AppDatabase.getInstance(this@DebugActivity)
            while (isActive) {
                dbSampleCount = db.sensorSampleDao().countAll()
                dbEventCount = db.eventDao().countAll()
                latestEvents = db.eventDao().latest(5)
                sampleSync = SyncCounts(
                    db.sensorSampleDao().countByStatus(SyncStatus.PENDING),
                    db.sensorSampleDao().countByStatus(SyncStatus.SYNCED),
                    db.sensorSampleDao().countByStatus(SyncStatus.CONFLICT)
                )
                eventSync = SyncCounts(
                    db.eventDao().count(SyncStatus.PENDING),
                    db.eventDao().count(SyncStatus.SYNCED),
                    db.eventDao().count(SyncStatus.CONFLICT)
                )
                delay(1_000)
            }
        }
        scope.launch {
            while (isActive) {
                statusView.text = render()
                graphView.update(DeviceInputs.history.value, SystemClock.elapsedRealtime())
                delay(500)
            }
        }
    }

    override fun onStop() {
        scope.coroutineContext.cancelChildren()
        locationCallback?.let { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it) }
        locationCallback = null
        super.onStop()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startDistanceUpdates() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                val h = home
                currentDistanceM = h?.let {
                    HomeGeofenceRules.distanceMeters(it.latitude, it.longitude, location.latitude, location.longitude).toInt()
                }
            }
        }
        locationCallback = callback
        LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_000L).build(),
            callback,
            mainLooper
        )
    }

    private fun render(): String {
        val d = DeviceInputs.diagnostics.value
        val g = DeviceInputs.gravity.value
        val s = d.stats
        val h = DeviceInputs.homeDiagnostics.value
        val now = SystemClock.elapsedRealtime()
        val elapsedSec = if (d.running) (now - d.startedAtMs) / 1000 else 0
        return buildString {
            appendLine("수집: ${if (d.running) "실행 중" else "중지"}  (경과 %d:%02d:%02d)".format(
                elapsedSec / 3600, elapsedSec % 3600 / 60, elapsedSec % 60
            ))
            appendLine("  시작 방식: " + when {
                !d.running -> "-"
                AlarmStateStore.isAutoStarted(this@DebugActivity) -> "알람 (기상 시각에 자동 종료)"
                else -> "수동 (자동 종료 안 함)"
            })
            val alarms = ServiceAlarms.scheduled(this@DebugActivity)
            val alarmClock = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
            appendLine("서비스 알람")
            appendLine("  다음 시작: ${alarms.startAtMs?.let { alarmClock.format(Date(it)) } ?: "예약 없음"}")
            appendLine("  다음 종료: ${alarms.endAtMs?.let { alarmClock.format(Date(it)) } ?: "예약 없음"}")
            appendLine("  종류: ${if (alarms.startAtMs == null) "-" else if (alarms.exact) "정확" else "근사"}" +
                "  (정확한 알람 허용: ${yesNo(ServiceAlarms.canScheduleExact(this@DebugActivity))})")
            appendLine("확인 알림 가능: ${yesNo(ConfirmationNotifier(this@DebugActivity).canNotify())}  (앱 알림 허용 + 개입 확인 채널)")
            val recheck = ConfirmationRecheck.status.value
            val nextCheckSec = recheck.nextCheckAtMs?.let { ((it - now) / 1000).coerceAtLeast(0) }
            appendLine("세션 상태: ${AppCoreProvider.get(this@DebugActivity).state.value.session}")
            appendLine("  트리거: ${DeviceInputs.triggerSatisfied.value}  (강제: ${DeviceInputs.triggerOverride.value ?: "정상 판정"})")
            appendLine("  재알림 ${recheck.renotifications}/${ConfirmationRecheck.MAX_RENOTIFICATIONS}회  " +
                "다음 확인까지 ${nextCheckSec?.let { "${it}초" } ?: "-"}  (간격 ${ConfirmationRecheck.intervalMs / 1000}초)")
            appendLine()
            appendLine("중력 x/y/z (m/s²)")
            appendLine(if (g == null) "  없음" else "  %.2f / %.2f / %.2f".format(g.x, g.y, g.z))
            appendLine("조도: ${d.illuminanceLux?.let { "%.1f lux".format(it) } ?: "없음"}")
            appendLine("화면: ${if (d.screenOn) "켜짐" else "꺼짐"}")
            appendLine()
            appendLine("침대 판정: ${DeviceInputs.bed.value}")
            appendLine("  윈도우 ${s.windowFill}/10 (판정에는 10개와 30초 유지가 필요)")
            appendLine()
            appendLine("틱 ${s.ticks}  유효 ${s.freshTicks}  끊김 ${s.staleTicks}")
            appendLine("최대 간격 ${s.maxGapMs} ms  (정상은 약 1000)")
            appendLine()
            appendLine("센서: 중력 ${yesNo(d.gravitySensorAvailable)}  조도 ${yesNo(d.lightSensorAvailable)}")
            appendLine()
            appendLine("집 안 여부: ${DeviceInputs.home.value}")
            appendLine("  지오펜스: ${if (h.registered) "등록됨 (반경 ${h.radiusMeters}m)" else "등록 안 됨"}  [${h.availability}]")
            appendLine("  권한: 정확한 위치 ${yesNo(h.fineGranted)} / 백그라운드 위치 ${yesNo(h.backgroundGranted)}")
            val distance = currentDistanceM
            appendLine("  현재 집까지 거리: ${if (distance == null) "-" else "${distance}m"}" +
                (h.radiusMeters?.let { r -> distance?.let { d -> "  (반경 ${r}m ${if (d <= r) "안" else "밖"})" } } ?: ""))
            appendLine("  오류: ${h.lastError ?: "없음"}")
            appendLine("  진입·이탈 기록 (알림이 온 순간의 집까지 거리)")
            if (h.recentTransitions.isEmpty()) {
                appendLine("    없음")
            } else {
                val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                for (t in h.recentTransitions.reversed()) {
                    appendLine("    ${clock.format(Date(t.atWallMs))}  ${t.transition}  ${t.distanceMeters?.let { "${it}m" } ?: "?"}")
                }
            }
            appendLine()
            val rec = DeviceInputs.recorderStatus.value
            appendLine("실험 단계(로컬 캐시): ${DeviceInputs.phase.value ?: "없음"}  (서버 조회는 미연결)")
            appendLine()
            appendLine("샘플 저장: ${if (rec.sampleGate.allowed) "조건 충족" else "안 함 - ${rec.sampleGate.reason?.label}"}")
            appendLine("  화면 이벤트 저장: ${if (rec.eventGate.allowed) "조건 충족" else "안 함 - ${rec.eventGate.reason?.label}"}")
            appendLine("  중력 센서 문제: ${rec.sensorProblem ?: "없음"}")
            val trig = DeviceInputs.triggerStatus.value
            appendLine()
            appendLine("트리거: ${if (trig.satisfied) "충족" else "미충족"}  누적 ${trig.accumulatedMs / 1000}초 / 300초")
            appendLine("  ${trig.blocked?.let { "지금 깨진 조건: ${it.label}" } ?: "지금 모든 조건 충족"}")
            appendLine("  조도 중앙값(10초): ${trig.medianLux?.let { "%.1f lux (기준 10 미만)".format(it) } ?: "없음"}")
            appendLine()
            appendLine("  보류 중 샘플: ${rec.heldSamples}  (화면 꺼짐 후 30초 유예)")
            appendLine("  이번 실행 저장: 샘플 ${rec.savedSamples}, 이벤트 ${rec.savedEvents}")
            appendLine("  DB 전체: 샘플 ${dbSampleCount}, 이벤트 ${dbEventCount}")
            appendLine("서버 동기화 (대기/완료/충돌)")
            appendLine("  샘플: ${sampleSync.pending} / ${sampleSync.synced} / ${sampleSync.conflict}")
            appendLine("  이벤트: ${eventSync.pending} / ${eventSync.synced} / ${eventSync.conflict}")
            appendLine("  측정 시작(measurementStartedAt): ${measurementStartedAt ?: "없음"}")
            appendLine("  최근 이벤트")
            if (latestEvents.isEmpty()) {
                appendLine("    없음")
            } else {
                for (e in latestEvents) appendLine("    ${e.occurredAt.substring(11, 19)}Z ${e.eventType}")
            }
        }
    }

    private data class SyncCounts(val pending: Int, val synced: Int, val conflict: Int)

    private fun yesNo(value: Boolean) = if (value) "있음" else "없음"

    companion object {
        private const val GRAPH_HEIGHT_DP = 360
        private const val OFFSET_1KM_DEGREES = 0.009
        private const val REQ_NOTIFICATIONS = 1
        private const val REQ_LOCATION = 2
        private const val REQ_BACKGROUND = 3
        const val EXTRA_START = "start"
        const val EXTRA_STOP = "stop"
        const val EXTRA_CONFIRM_NOTIFICATION = "confirm_notification"
        const val EXTRA_CONFIRM_RECHECK_SECONDS = "confirm_recheck_seconds"
        const val EXTRA_TRIGGER_OVERRIDE = "trigger_override"
        const val EXTRA_SELECT_TARGET = "select_target"
        const val EXTRA_HOME = "home"
        const val EXTRA_TEST_SETUP = "test_setup"
        const val EXTRA_PHASE = "phase"
        const val EXTRA_CLEAR_DB = "clear_db"
        const val EXTRA_ALARM_START_MIN = "alarm_start_min"
        const val EXTRA_ALARM_END_MIN = "alarm_end_min"
        const val EXTRA_SYNC_NOW = "sync_now"
        const val EXTRA_MEASUREMENT_STARTED_HOURS_AGO = "measurement_started_hours_ago"
    }
}
