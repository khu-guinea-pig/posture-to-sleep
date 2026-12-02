package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.ui.settings.BedtimeSettings

/*
 * 온보딩의 경계. 일반 경로 구현: 저장 [LocalOnboardingStore], 등록 [SupabaseRegistrar](서버 설정이 없으면
 * [NotConnectedRegistrar]), 권한 [AndroidPermissions]. 성공한 척하는 가짜 응답이나 가짜 데이터를 만들지 않는다.
 */

/** 동의·참여자 ID·등록 상태 저장. 일반 경로는 [LocalOnboardingStore](참여자 ID는 main `LocalSettings`). */
interface OnboardingStore {
    fun load(): OnboardingProgress
    fun save(progress: OnboardingProgress)
}

/**
 * 참여자 등록: `ExperimentApi.registerParticipant(id, 취침, 기상)` 성공 후 `startMeasurement(id)`를 부르고
 * 결과를 돌려준다. 중복 ID(409/23505)는 [RegistrationStatus.DuplicateId].
 * `ExperimentApi`는 suspend 함수라, 구현하는 쪽이 코루틴에서 부르고 [onResult]를 메인 스레드에서 부른다.
 */
fun interface ParticipantRegistrar {
    fun register(participantId: String, settings: BedtimeSettings, onResult: (RegistrationStatus) -> Unit)
}

/** 서버 설정(Supabase 주소·키)이 없는 빌드. 서버에 보내지 않고 [RegistrationStatus.NotConnected]만 돌려준다. */
object NotConnectedRegistrar : ParticipantRegistrar {
    override fun register(participantId: String, settings: BedtimeSettings, onResult: (RegistrationStatus) -> Unit) =
        onResult(RegistrationStatus.NotConnected)
}

/**
 * 권한 화면에 보여 줄 항목(문서·역할 기준. "사용량 접근"은 문서에 없어 넣지 않는다).
 * [settingsSteps]: 시스템 설정 화면에서 참여자가 누를 순서. 항목 아래와 설정 열기 전 안내 창에 보여 준다.
 */
enum class PermissionItem(val title: String, val description: String, val settingsSteps: List<String> = emptyList()) {
    LOCATION(
        "위치 권한 (항상 허용)", "앱이 꺼져 있어도 집에 들어오고 나가는 것을 알 수 있게 해요. 위치는 서버로 보내지 않아요.",
        listOf("권한", "위치", "'항상 허용' 선택", "'정확한 위치 사용' 켜기")
    ),
    HOME_LOCATION("집 위치", "어디가 집인지 정해요(반경 100m). 집 안에 있을 때만 개입하며, 위치는 기기에만 저장해요."),
    NOTIFICATIONS(
        "알림", "취침 시간에 개입을 시작할지 알림으로 물어봐요.",
        listOf("알림", "'알림 허용' 켜기", "'개입 확인' 켜기")
    ),
    OVERLAY(
        "다른 앱 위에 표시", "자세 안내와 화면 가림을 다른 앱 위에 보여 줘요.",
        listOf("목록에서 'Posture to Sleep' 선택", "'다른 앱 위에 표시' 허용")
    ),
    GRAYSCALE("흑백 설정", "자세에서 벗어나면 화면을 흑백으로 바꿔요."),
    MOTION("동작 센서", "중력 센서로 자세를 측정해요."),
    BATTERY(
        "배터리 제한 없음", "밤새 측정이 멈추지 않도록 배터리 사용을 제한하지 않아요.",
        listOf("배터리", "'제한 없음' 체크")
    )
}

enum class PermissionState(val label: String) {
    GRANTED("사용함"),
    NEEDED("허용 필요"),
    /** A의 권한 처리·Manifest가 아직 없음. */
    NOT_CONNECTED("연결 전"),
    /** 일반 앱이 받을 수 없어 연구자가 PC(adb)로 한 번 부여해야 함. */
    RESEARCHER_GRANT("연구자/PC 부여 필요"),
    /** 앱 Manifest에 권한 선언이 없어 지금 빌드로는 쓸 수 없음(공용 Manifest 변경은 팀 합의 항목). */
    NOT_DECLARED("미지원(합의 필요)"),
    /** 기기에 필요한 센서가 없음. 설정으로 해결할 수 없다. */
    UNAVAILABLE("기기 미지원"),
    /** 별도 Android 권한이 필요 없음. */
    NOT_REQUIRED("권한 불필요")
}

/** 권한 상태와 요청. 일반 경로 구현은 [AndroidPermissions](main Manifest에 선언된 권한만 요청한다). */
interface PermissionStatusSource {
    fun status(item: PermissionItem): PermissionState
    /** 설정 버튼. 요청할 수 있으면 true. 연결 전이면 아무것도 하지 않고 false. */
    fun request(item: PermissionItem): Boolean = false

    /** 요청 결과가 나중에 오면(시스템 권한 창, 위치 측정) [listener]를 불러 화면을 다시 그리게 한다. */
    fun setOnChanged(listener: (() -> Unit)?) = Unit
}

