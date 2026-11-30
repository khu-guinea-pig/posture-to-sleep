package com.example.posturetosleep.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.posturetosleep.ui.home.ParticipantInfoSource
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.sensing.SensorHub

/*
 * 온보딩의 연결 지점. A(로컬 저장·권한·지오펜스)와 A·C(서버 등록)가 실제 구현을 넣는다.
 * 지금 있는 구현은 모두 "연결 전"이며, 성공한 척하는 가짜 응답이나 가짜 데이터를 만들지 않는다.
 */

/** 동의·참여자 ID·등록 상태 저장. [연결 지점] A의 로컬 저장으로 바꾼다. */
interface OnboardingStore {
    fun load(): OnboardingProgress
    fun save(progress: OnboardingProgress)
}

/** 메모리 저장(기존 [com.example.posturetosleep.ui.settings.InMemoryBedtimeSettingsStore]와 같은 방식). 앱을 다시 켜면 초기화된다(알려진 한계). */
class InMemoryOnboardingStore : OnboardingStore {
    private var current = OnboardingProgress()
    override fun load(): OnboardingProgress = current
    override fun save(progress: OnboardingProgress) {
        current = progress
    }

    companion object {
        val shared = InMemoryOnboardingStore()
    }
}

/**
 * 참여자 등록. [연결 지점] A·C: `ExperimentApi.registerParticipant(id, 취침, 기상)` 성공 후 `startMeasurement(id)`를 부르고
 * 결과를 돌려준다. 중복 ID(409/23505)는 [RegistrationStatus.DuplicateId].
 * `ExperimentApi`는 suspend 함수라, 구현하는 쪽이 코루틴에서 부르고 [onResult]를 메인 스레드에서 부른다.
 */
fun interface ParticipantRegistrar {
    fun register(participantId: String, settings: BedtimeSettings, onResult: (RegistrationStatus) -> Unit)
}

/** 등록 경로 연결 전. 서버에 보내지 않고 [RegistrationStatus.NotConnected]만 돌려준다. */
object NotConnectedRegistrar : ParticipantRegistrar {
    override fun register(participantId: String, settings: BedtimeSettings, onResult: (RegistrationStatus) -> Unit) =
        onResult(RegistrationStatus.NotConnected)
}

/** 권한 화면에 보여 줄 항목(문서·역할 기준. "사용량 접근"은 문서에 없어 넣지 않는다). */
enum class PermissionItem(val title: String, val description: String) {
    LOCATION("위치 · 집 지오펜스", "집 안에 있을 때만 개입해요. 위치는 기기에만 두고 서버로 보내지 않아요."),
    HOME_LOCATION("집 위치 설정", "집 중심 좌표(반경 100m)를 기기에 저장해요."),
    NOTIFICATIONS("알림", "취침 시간에 개입을 시작할지 알림으로 물어봐요."),
    OVERLAY("다른 앱 위에 표시", "목표 시간까지 화면을 점진적으로 가려요."),
    GRAYSCALE("흑백 설정", "자세에서 벗어나면 화면을 흑백으로 바꿔요."),
    MOTION("동작 센서", "중력 센서로 자세를 측정해요.")
}

enum class PermissionState(val label: String) {
    GRANTED("사용함"),
    NEEDED("허용 필요"),
    /** A의 권한 처리·Manifest가 아직 없음. */
    NOT_CONNECTED("연결 전"),
    /** 일반 앱이 받을 수 없어 연구자가 PC(adb)로 한 번 부여해야 함. */
    RESEARCHER_GRANT("연구자/PC 부여 필요"),
    /** 별도 Android 권한이 필요 없음. */
    NOT_REQUIRED("권한 불필요")
}

/** 권한 상태와 요청. [연결 지점] A가 Manifest 권한·런타임 요청·지오펜스 등록과 함께 구현한다. */
interface PermissionStatusSource {
    fun status(item: PermissionItem): PermissionState
    /** 설정 버튼. 요청할 수 있으면 true. 연결 전이면 아무것도 하지 않고 false. */
    fun request(item: PermissionItem): Boolean = false
}

/**
 * A 연결 전의 권한 상태. 흑백만 실제로 확인한다(B의 출력 경로이며 권한 확인만 하고 설정은 바꾸지 않는다).
 */
class NotConnectedPermissions(context: Context) : PermissionStatusSource {
    private val grayscale = SystemGrayscaleOutput(context)
    override fun status(item: PermissionItem): PermissionState = when (item) {
        PermissionItem.LOCATION, PermissionItem.HOME_LOCATION,
        PermissionItem.NOTIFICATIONS, PermissionItem.OVERLAY -> PermissionState.NOT_CONNECTED
        PermissionItem.GRAYSCALE -> if (grayscale.isAvailable()) PermissionState.GRANTED else PermissionState.RESEARCHER_GRANT
        PermissionItem.MOTION -> PermissionState.NOT_REQUIRED
    }
}

/** Manifest와 기기 capability만 읽어 권한 화면에 현재 상태를 보여 주는 adapter. */
class AndroidPermissionStatusSource(context: Context) : PermissionStatusSource {
    private val appContext = context.applicationContext
    private val sensorHub = SensorHub(appContext)
    private val grayscale = SystemGrayscaleOutput(appContext)

    override fun status(item: PermissionItem): PermissionState = when (item) {
        PermissionItem.LOCATION, PermissionItem.HOME_LOCATION -> locationState()
        PermissionItem.NOTIFICATIONS -> notificationState()
        PermissionItem.OVERLAY -> PermissionState.NOT_CONNECTED
        PermissionItem.GRAYSCALE -> if (grayscale.isAvailable()) PermissionState.GRANTED else PermissionState.RESEARCHER_GRANT
        PermissionItem.MOTION -> if (sensorHub.gravitySensorAvailable) PermissionState.GRANTED else PermissionState.NEEDED
    }

    private fun locationState(): PermissionState {
        val fine = appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return if (fine && background) PermissionState.GRANTED else PermissionState.NEEDED
    }

    private fun notificationState(): PermissionState = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    ) PermissionState.GRANTED else PermissionState.NEEDED
}

/**
 * 참여자 화면(내 프로필)에 보여 줄 정보. 참여자 ID 옆에 등록 상태를 붙인다(예: "P001 · 서버 등록 연결 전").
 * 실험 단계·달성 기록은 A·C 연결 전이라 null(화면에는 "상태 확인 전"·"집계 준비 중").
 */
class OnboardingParticipantInfo(private val store: OnboardingStore) : ParticipantInfoSource {
    override fun participantId(): String? {
        val p = store.load()
        val id = p.participantId ?: return null
        return "$id · ${OnboardingFlow.registrationLabel(p.registration)}"
    }

    override fun experimentPhase(): ExperimentPhase? = null
    override fun achievementSummary(): String? = null
}
