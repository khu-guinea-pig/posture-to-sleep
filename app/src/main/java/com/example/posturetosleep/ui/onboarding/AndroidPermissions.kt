package com.example.posturetosleep.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.example.posturetosleep.data.local.DEFAULT_HOME_RADIUS_METERS
import com.example.posturetosleep.data.local.HomeLocation
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.location.GeofenceController
import com.example.posturetosleep.location.await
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
        val gravitySensor: Boolean
    )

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
 * - 위치: 정확한 위치 → 백그라운드 위치 순으로 요청(지오펜스 조건).
 * - 알림: Android 13 이상 `POST_NOTIFICATIONS`.
 * - 다른 앱 위 표시: 시스템 설정 화면("다른 앱 위에 표시")을 연다. 돌아오면 상태를 다시 그린다.
 * - 흑백: 앱이 요청할 수 없다(연구자가 PC로 부여). 상태만 보여 준다.
 * - 집 위치: 현재 위치를 한 번 읽어 main `LocalSettings.homeLocation`(반경 100m)에 저장하고 main 지오펜스를 다시 맞춘다.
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

    /** Activity가 끝날 때 진행 중인 위치 측정을 멈춘다. */
    fun release() {
        listener = null
        scope.cancel()
    }

    override fun status(item: PermissionItem): PermissionState = PermissionRules.status(item, facts())

    override fun request(item: PermissionItem): Boolean = when (item) {
        PermissionItem.LOCATION -> requestLocation()
        PermissionItem.NOTIFICATIONS ->
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                requestRuntime(Manifest.permission.POST_NOTIFICATIONS, REQ_NOTIFICATIONS)
        PermissionItem.HOME_LOCATION -> saveHomeHere()
        PermissionItem.OVERLAY -> openOverlaySettings()
        else -> false
    }

    private fun facts() = PermissionRules.Facts(
        fineLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION),
        backgroundLocation = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS),
        homeSaved = homeSavedHere || settings.current.homeLocation != null,
        overlayDeclared = Manifest.permission.SYSTEM_ALERT_WINDOW in declared,
        overlayGranted = Settings.canDrawOverlays(app),
        secureSettingsDeclared = Manifest.permission.WRITE_SECURE_SETTINGS in declared,
        secureSettingsGranted = SystemGrayscaleOutput(app).isAvailable(),
        gravitySensor = app.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_GRAVITY) != null
    )

    private fun openOverlaySettings(): Boolean {
        if (Manifest.permission.SYSTEM_ALERT_WINDOW !in declared) return false
        toast("목록에서 이 앱을 찾아 '다른 앱 위에 표시'를 허용해 주세요.")
        activity.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", app.packageName, null))
        )
        return true
    }

    private fun requestLocation(): Boolean {
        val step = PermissionRules.nextLocationStep(
            granted(Manifest.permission.ACCESS_FINE_LOCATION), granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        )
        return when (step) {
            PermissionRules.LocationStep.FOREGROUND -> requestRuntime(
                Manifest.permission.ACCESS_FINE_LOCATION, REQ_LOCATION,
                extra = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            PermissionRules.LocationStep.BACKGROUND -> {
                toast("다음 화면에서 위치 권한을 '항상 허용'으로 바꿔 주세요.")
                requestRuntime(Manifest.permission.ACCESS_BACKGROUND_LOCATION, REQ_BACKGROUND_LOCATION)
            }
            PermissionRules.LocationStep.DONE -> false
        }
    }

    private fun requestRuntime(permission: String, code: Int, extra: Array<String> = emptyArray()): Boolean {
        val key = "asked_$permission"
        val asked = prefs.getString(key) == "1"
        if (PermissionRules.shouldOpenSettings(asked, activity.shouldShowRequestPermissionRationale(permission))) {
            toast("설정에서 권한을 허용해 주세요.")
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))
            )
            return true
        }
        prefs.putString(key, "1")
        activity.requestPermissions(arrayOf(permission) + extra, code)
        return true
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
                settingsStore.update {
                    it.copy(homeLocation = HomeLocation(here.latitude, here.longitude,
                        it.homeLocation?.radiusMeters ?: DEFAULT_HOME_RADIUS_METERS))
                }
                homeSavedHere = true
                toast("지금 위치를 집으로 저장했어요(반경 ${DEFAULT_HOME_RADIUS_METERS}m, 기기에만 저장).")
                notifyChanged()
                // main 지오펜스를 새 집 위치로 다시 등록한다(권한이 모자라면 main이 등록하지 않고 UNKNOWN으로 둔다).
                GeofenceController(app, settingsStore).sync(force = true)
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
        const val REQ_LOCATION = 4101
        const val REQ_BACKGROUND_LOCATION = 4102
        const val REQ_NOTIFICATIONS = 4103
    }
}
