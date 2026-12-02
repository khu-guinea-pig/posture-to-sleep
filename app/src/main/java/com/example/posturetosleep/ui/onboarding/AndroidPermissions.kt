package com.example.posturetosleep.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import com.example.posturetosleep.data.local.DEFAULT_HOME_RADIUS_METERS
import com.example.posturetosleep.data.local.HomeLocation
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.location.GeofenceController
import com.example.posturetosleep.location.await
import com.example.posturetosleep.notification.ConfirmationNotifier
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.settings.LocalSettingsMirror
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 권한 화면이 보여 줄 상태를 사실값에서 정한다(순수 로직, 단위 시험 대상). */
object PermissionRules {
    data class Facts(
        val fineLocation: Boolean,
        val backgroundLocation: Boolean,
        val notifications: Boolean,
        val homeSaved: Boolean,
        val overlayDeclared: Boolean,
        /** 참여자가 "다른 앱 위에 표시"를 허용했는지(`Settings.canDrawOverlays`). */
        val overlayGranted: Boolean,
        val secureSettingsDeclared: Boolean,
        val secureSettingsGranted: Boolean,
        val gravitySensor: Boolean,
        /** 배터리 최적화 예외인지(`PowerManager.isIgnoringBatteryOptimizations`). */
        val batteryUnrestricted: Boolean
    )

    /** 등록 전에 모두 [PermissionState.GRANTED]여야 하는 항목. 동작 센서는 가속도계로 대신할 수 있어 넣지 않는다. */
    val REQUIRED_FOR_REGISTRATION = listOf(
        PermissionItem.LOCATION,
        PermissionItem.HOME_LOCATION,
        PermissionItem.NOTIFICATIONS,
        PermissionItem.OVERLAY,
        PermissionItem.GRAYSCALE,
        PermissionItem.BATTERY
    )

    /** 등록하려면 더 갖춰야 하는 항목. 비어 있으면 등록할 수 있다. */
    fun missingForRegistration(statusOf: (PermissionItem) -> PermissionState): List<PermissionItem> =
        REQUIRED_FOR_REGISTRATION.filter { statusOf(it) != PermissionState.GRANTED }

    fun status(item: PermissionItem, f: Facts): PermissionState = when (item) {
        // main 지오펜스는 정확한 위치와 백그라운드 위치가 모두 있어야 등록된다(HomeGeofenceRules.availability).
        PermissionItem.LOCATION -> if (f.fineLocation && f.backgroundLocation) PermissionState.GRANTED else PermissionState.NEEDED
        PermissionItem.HOME_LOCATION -> if (f.homeSaved) PermissionState.GRANTED else PermissionState.NEEDED
        PermissionItem.NOTIFICATIONS -> if (f.notifications) PermissionState.GRANTED else PermissionState.NEEDED
        PermissionItem.OVERLAY -> when {
            !f.overlayDeclared -> PermissionState.NOT_DECLARED
            f.overlayGranted -> PermissionState.GRANTED
            else -> PermissionState.NEEDED
        }
        PermissionItem.GRAYSCALE -> when {
            !f.secureSettingsDeclared -> PermissionState.NOT_DECLARED // adb로도 부여할 수 없다
            f.secureSettingsGranted -> PermissionState.GRANTED
            else -> PermissionState.RESEARCHER_GRANT
        }
        PermissionItem.MOTION -> if (f.gravitySensor) PermissionState.GRANTED else PermissionState.UNAVAILABLE
        PermissionItem.BATTERY -> if (f.batteryUnrestricted) PermissionState.GRANTED else PermissionState.NEEDED
    }

    enum class LocationStep { FOREGROUND, BACKGROUND, DONE }

    /** 위치는 정확한 위치를 먼저 받고, 그다음 백그라운드 위치를 따로 요청한다(Android 11 이상의 규칙). */
    fun nextLocationStep(fine: Boolean, background: Boolean): LocationStep = when {
        !fine -> LocationStep.FOREGROUND
        !background -> LocationStep.BACKGROUND
        else -> LocationStep.DONE
    }

    /**
     * 시스템 권한 창을 다시 띄울 수 없는 상태(두 번 거절 등)면 true → 앱 설정 화면으로 보낸다.
     * 처음 요청하기 전에도 rationale은 false이므로 "요청한 적 있음"을 함께 본다.
     */
    fun shouldOpenSettings(askedBefore: Boolean, showRationale: Boolean): Boolean = askedBefore && !showRationale
}

/**
 * 일반 경로의 권한 상태·요청. main Manifest에 선언된 권한만 요청하고 Manifest는 바꾸지 않는다.
 * - 위치: 정확한 위치 → 백그라운드 위치 순으로 요청(지오펜스 조건). 정확한 위치를 허용하면 설정을 다시 누르지 않아도
 *   이어서 백그라운드 위치를 요청한다([onPermissionResult]). 시스템 창에는 '항상 허용'이 없어서다.
 * - 알림: Android 13 이상 `POST_NOTIFICATIONS`를 요청한다. 상태는 main 확인 알림과 같은 기준
 *   ([ConfirmationNotifier.canNotify]: 앱 알림 허용 + "개입 확인" 채널 켜짐)으로 보여 주고, 권한은 있는데 알림이 꺼져 있으면
 *   앱 알림 설정 화면을 연다. 권한이 없으면 main이 알림을 조용히 건너뛴다(PR #22).
 * - 다른 앱 위 표시: 시스템 설정 화면("다른 앱 위에 표시")을 연다. 돌아오면 상태를 다시 그린다.
 * - 흑백: 앱이 요청할 수 없다(연구자가 PC로 부여). 상태만 보여 준다.
 * - 시스템 설정 화면으로 보낼 때는 먼저 [PermissionItem.settingsSteps]를 안내 창으로 보여 주고, "설정 열기"를 눌러야 연다.
 *   토스트는 금방 사라져서 쓰지 않는다.
 * - 배터리: 이 앱의 앱 정보 화면을 연다(앱 배터리 화면을 바로 여는 공개 방법은 없다). 바로 묻는 창
 *   (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)은 쓰지 않는다.
 * - 집 위치: "현재 위치를 집으로" 또는 "주소로 찾기"([HomeAddressSearch])로 고른 좌표를 main
 *   `LocalSettings.homeLocation`(반경 100m)에 저장하고 main 지오펜스를 다시 맞춘다. 저장한 뒤에도 바꿀 수 있다.
 *   좌표는 기기 안에만 두고 화면·로그에 남기지 않는다.
 * 시스템 창의 결과는 Activity가 [notifyChanged]로 알려 준다.
 */
class AndroidPermissions(
    private val activity: Activity,
    private val settings: LocalSettingsMirror,
    private val settingsStore: LocalSettingsStore,
    private val prefs: UiPrefs
) : PermissionStatusSource {
    private val app = activity.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listener: (() -> Unit)? = null
    private var homeSavedHere = false
    private var savingHome = false
    private val declared: Set<String> by lazy { requestedPermissions() }

    override fun setOnChanged(listener: (() -> Unit)?) {
        this.listener = listener
    }

    /** 권한 창에서 돌아왔을 때·화면이 다시 보일 때 부른다. */
    fun notifyChanged() {
        listener?.invoke()
    }

    /** 시스템 권한 창의 결과. 정확한 위치를 받았으면 이어서 '항상 허용'을 요청한다. */
    fun onPermissionResult(requestCode: Int) {
        if (requestCode == REQ_LOCATION &&
            PermissionRules.nextLocationStep(
                granted(Manifest.permission.ACCESS_FINE_LOCATION), granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            ) == PermissionRules.LocationStep.BACKGROUND
        ) {
            requestLocation()
        }
        notifyChanged()
    }

    /** Activity가 끝날 때 진행 중인 위치 측정을 멈춘다. */
    fun release() {
        listener = null
        scope.cancel()
    }

    override fun status(item: PermissionItem): PermissionState = PermissionRules.status(item, facts())

    override fun request(item: PermissionItem): Boolean = when (item) {
        PermissionItem.LOCATION -> requestLocation()
        PermissionItem.NOTIFICATIONS -> requestNotifications()
        PermissionItem.HOME_LOCATION -> chooseHomeMethod()
        PermissionItem.OVERLAY -> openOverlaySettings()
        PermissionItem.BATTERY -> openBatterySettings()
        else -> false
    }

    private fun facts() = PermissionRules.Facts(
        fineLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION),
        backgroundLocation = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        notifications = notificationPermissionGranted() && ConfirmationNotifier(app).canNotify(),
        homeSaved = homeSavedHere || settings.current.homeLocation != null,
        overlayDeclared = Manifest.permission.SYSTEM_ALERT_WINDOW in declared,
        overlayGranted = Settings.canDrawOverlays(app),
        secureSettingsDeclared = Manifest.permission.WRITE_SECURE_SETTINGS in declared,
        secureSettingsGranted = SystemGrayscaleOutput(app).isAvailable(),
        // 중력 센서가 없으면 가속도계로 대신한다(SensorHub).
        gravitySensor = app.getSystemService(SensorManager::class.java)?.let {
            it.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } != null,
        batteryUnrestricted = app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true
    )

    /** 설정 화면에서 누를 순서를 안내 창으로 보여 주고, "설정 열기"를 누르면 [open]을 부른다. */
    private fun guideThen(steps: List<String>, open: () -> Unit): Boolean {
        AlertDialog.Builder(activity)
            .setTitle("설정에서 이렇게 바꿔 주세요")
            .setMessage(steps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n"))
            .setPositiveButton("설정 열기") { _, _ -> open() }
            .setNegativeButton("취소", null)
            .show()
        return true
    }

    private fun openAppDetails() = activity.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))
    )

    private fun openBatterySettings(): Boolean = guideThen(PermissionItem.BATTERY.settingsSteps) { openAppDetails() }

    private fun openOverlaySettings(): Boolean {
        if (Manifest.permission.SYSTEM_ALERT_WINDOW !in declared) return false
        return guideThen(PermissionItem.OVERLAY.settingsSteps) {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", app.packageName, null))
            )
        }
    }

    private fun notificationPermissionGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS)

    /** 권한이 없으면 요청하고, 권한은 있는데 알림(또는 "개입 확인" 채널)이 꺼져 있으면 앱 알림 설정을 연다. */
    private fun requestNotifications(): Boolean {
        if (!notificationPermissionGranted()) {
            return requestRuntime(
                Manifest.permission.POST_NOTIFICATIONS, REQ_NOTIFICATIONS, settingsSteps = PermissionItem.NOTIFICATIONS.settingsSteps
            )
        }
        // 앱 알림 설정 화면이 바로 열리므로 첫 단계("알림")는 뺀다.
        return guideThen(PermissionItem.NOTIFICATIONS.settingsSteps.drop(1)) {
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName))
        }
    }

    private fun requestLocation(): Boolean {
        val step = PermissionRules.nextLocationStep(
            granted(Manifest.permission.ACCESS_FINE_LOCATION), granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        )
        return when (step) {
            PermissionRules.LocationStep.FOREGROUND -> requestRuntime(
                Manifest.permission.ACCESS_FINE_LOCATION, REQ_LOCATION,
                extra = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
                settingsSteps = PermissionItem.LOCATION.settingsSteps
            )
            PermissionRules.LocationStep.BACKGROUND -> guideThen(PermissionItem.LOCATION.settingsSteps) {
                requestRuntime(Manifest.permission.ACCESS_BACKGROUND_LOCATION, REQ_BACKGROUND_LOCATION, settingsSteps = null)
            }
            PermissionRules.LocationStep.DONE -> false
        }
    }

    /**
     * [settingsSteps]: 시스템 창을 띄울 수 없어 앱 정보 화면으로 보낼 때 안내 창에 보여 줄 순서.
     * null이면 이미 안내했으므로 바로 연다.
     */
    private fun requestRuntime(
        permission: String,
        code: Int,
        extra: Array<String> = emptyArray(),
        settingsSteps: List<String>?
    ): Boolean {
        val key = "asked_$permission"
        val asked = prefs.getString(key) == "1"
        if (PermissionRules.shouldOpenSettings(asked, activity.shouldShowRequestPermissionRationale(permission))) {
            return if (settingsSteps == null) { openAppDetails(); true } else guideThen(settingsSteps) { openAppDetails() }
        }
        prefs.putString(key, "1")
        activity.requestPermissions(arrayOf(permission) + extra, code)
        return true
    }

    /** 집 위치를 정하는 방법 고르기: 지금 있는 곳 또는 주소 검색(현재 위치가 아닌 곳). */
    private fun chooseHomeMethod(): Boolean {
        if (savingHome) return false
        AlertDialog.Builder(activity)
            .setTitle("집 위치 정하기")
            .setMessage("지금 집에 있다면 '현재 위치', 다른 곳에서 정한다면 '주소로 찾기'를 골라 주세요.")
            .setPositiveButton("주소로 찾기") { _, _ ->
                Log.i(TAG, "집 위치: 주소로 찾기 선택")
                addressSearch.open()
            }
            .setNeutralButton("현재 위치") { _, _ ->
                Log.i(TAG, "집 위치: 현재 위치 선택")
                saveHomeHere()
            }
            .setNegativeButton("취소", null)
            .show()
        return true
    }

    private val addressSearch by lazy {
        HomeAddressSearch(
            activity,
            launch = { block -> scope.launch { block() } },
            toast = ::toast
        ) { picked ->
            Log.i(TAG, "집 위치: 주소 검색 결과 선택")
            scope.launch { storeHome(picked.latitude, picked.longitude, "주소로 찾은 '${picked.label}'을(를) 집으로 저장했어요", "주소") }
        }
    }

    @SuppressLint("MissingPermission") // 바로 위에서 정확한 위치 권한을 확인한다.
    private fun saveHomeHere(): Boolean {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            toast("먼저 위치 권한을 허용해 주세요.")
            return requestLocation()
        }
        if (savingHome) return false
        savingHome = true
        toast("현재 위치를 확인하는 중이에요.")
        scope.launch {
            try {
                val here = LocationServices.getFusedLocationProviderClient(app)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
                    .await()
                if (here == null) {
                    toast("현재 위치를 확인하지 못했어요. 위치를 켜고 다시 시도해 주세요.")
                    return@launch
                }
                storeHome(here.latitude, here.longitude, "현재 위치를 집으로 저장했어요", "현재 위치")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("집 위치를 저장하지 못했어요. 다시 시도해 주세요.")
            } finally {
                savingHome = false
            }
        }
        return true
    }

    /**
     * 집 좌표를 main 설정에 저장하고(반경은 기존 값, 없으면 100m) main 지오펜스를 다시 맞춘다.
     * 권한이 모자라면 main이 지오펜스를 등록하지 않고 집 안 여부를 UNKNOWN으로 둔다.
     */
    private suspend fun storeHome(latitude: Double, longitude: Double, message: String, method: String) {
        try {
            settingsStore.update {
                it.copy(homeLocation = HomeLocation(latitude, longitude, it.homeLocation?.radiusMeters ?: DEFAULT_HOME_RADIUS_METERS))
            }
            homeSavedHere = true
            Log.i(TAG, "집 위치 저장: $method") // 좌표는 남기지 않는다
            toast("$message(반경 ${DEFAULT_HOME_RADIUS_METERS}m, 기기에만 저장).")
            notifyChanged()
            GeofenceController(app, settingsStore).sync(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast("집 위치를 저장하지 못했어요. 다시 시도해 주세요.")
        }
    }

    private fun granted(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()

    private fun requestedPermissions(): Set<String> = try {
        val pm = app.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        }
        info.requestedPermissions?.toSet().orEmpty()
    } catch (e: Exception) {
        emptySet()
    }

    companion object {
        private const val TAG = "PTS-B"
        const val REQ_LOCATION = 4101
        const val REQ_BACKGROUND_LOCATION = 4102
        const val REQ_NOTIFICATIONS = 4103
    }
}
