package com.example.posturetosleep.ui.dev

/** 개발자 메뉴 구역(6단계). */
enum class DevSection(val title: String) {
    INTERVENTION("개입 시험"),
    POSTURE("자세·후보 시험"),
    LEGACY("보존된 이전 시험")
}

/**
 * 개발자 메뉴 항목. 모두 디버그 빌드 전용 시험이며 실제 사용자 데이터·AppState·서버·이벤트 기록과 격리된다.
 * [legacy]는 이전 화면(삭제하지 않고 보존). 메뉴에 "이전" 표시와 새 화면과의 차이를 적는다.
 */
enum class DevEntry(val section: DevSection, val title: String, val subtitle: String, val legacy: Boolean) {
    INTERVENTION_FINAL(DevSection.INTERVENTION, "개입 흐름 시험",
        "주 시험 · 최종 화면(확인 시트·목표 밖 흑백+3D 안내·목표 안 모서리 가림) + 가짜 A·가짜 시계", false),
    MASK_COMPARE(DevSection.INTERVENTION, "화면 가림 비교 시험",
        "검정·블러·불투명 유리·없음 · 크기·곡률·강도 조절(실제 개입에도 적용) · 미리보기 · 다른 앱 위 시험", false),
    CANDIDATES(DevSection.POSTURE, "후보 화면 시험",
        "시험 후보로 후보 목록·3D 목표 미리보기·시험 선택", false),
    GUIDE_3D(DevSection.POSTURE, "3D 자세 안내 시험",
        "실제 센서·목표 캡처·시험 후보 · 판정값·방식·출처·좌우·위아래", false),
    LEGACY_FLOW(DevSection.LEGACY, "개입 흐름 진단",
        "이전 글자 화면 · 같은 가짜 A 규칙 · 머리 방향 표시·명령 기록 (최종 화면 아님, 11-30 새 방식으로 최소 수정)", true),
    LEGACY_POSTURE(DevSection.LEGACY, "자세·효과 시험",
        "이전 화면 · X/Y/Z 축별 가짜 중력 · 센서값 없음 · 수동 세션 전이 (11-30 새 방식으로 최소 수정)", true),
    LEGACY_DEV_MODE(DevSection.LEGACY, "이전 개발자 화면",
        "예전 개발자 모드(실시간 상태·시험 버튼 2개). 같은 내용이 이 메뉴에 있음", true)
}

/** 권한 하나의 표시 상태. */
data class DevPermissionRow(val title: String, val permission: String, val state: String)

/** 개발자 메뉴 순수 로직(Android 의존 없음). */
object DevMenuModel {
    const val BANNER = "개발자 모드 · 디버그 빌드 전용 · 시험 흐름 · 기록·서버 저장 안 함"
    const val NOT_DECLARED = "연결 전"
    /** 권한 구역 안내(짧은 상태 문구 대신 한 번만). */
    const val PERMISSION_NOTE = "다른 앱 위 표시는 참여자가 설정에서, 흑백 설정은 연구자가 PC(adb)로 한 번 허용해요. 허용되면 실제 개입은 휴대폰 전체에 효과를 걸고, 개발자 시험 화면은 계속 앱 안 미리보기만 보여 줘요."
    const val NEEDED = "허용 필요"
    const val GRANTED = "허용됨"
    const val NOT_CONNECTED = "값 없음"

    /** 설정 탭에 개발자 모드 한 줄을 보일지. 디버그 빌드(debuggable)에서만. */
    fun visible(isDebuggable: Boolean): Boolean = isDebuggable

    fun sections(): List<Pair<DevSection, List<DevEntry>>> =
        DevSection.entries.map { s -> s to DevEntry.entries.filter { it.section == s } }

    /**
     * 실제 효과에 필요한 권한. Manifest에 없으면 "권한 연결 전"(앱 안 미리보기만 가능).
     * Manifest는 이번 단계에서 바꾸지 않는다.
     */
    val PERMISSIONS = listOf(
        "다른 앱 위 표시(테두리·가림)" to "android.permission.SYSTEM_ALERT_WINDOW",
        "시스템 흑백" to "android.permission.WRITE_SECURE_SETTINGS",
        "포그라운드 서비스" to "android.permission.FOREGROUND_SERVICE"
    )

    fun permissionRows(declared: Set<String>, granted: Set<String>): List<DevPermissionRow> =
        PERMISSIONS.map { (title, p) ->
            DevPermissionRow(title, p, when {
                p !in declared -> NOT_DECLARED
                p in granted -> GRANTED
                else -> NEEDED
            })
        }

    /** 상태 값: 연결 전(null)이면 "연결 전". 예시 숫자를 만들지 않는다. */
    fun statusValue(value: String?): String = value ?: NOT_CONNECTED

    /** 보존해야 하는 기능 → 그 기능을 시험할 수 있는 메뉴 항목(6단계 확인용). */
    val PRESERVED: Map<String, List<DevEntry>> = mapOf(
        "실제 센서 켜기·끄기" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.GUIDE_3D, DevEntry.LEGACY_FLOW),
        "센서 목표 자세 캡처" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.GUIDE_3D, DevEntry.LEGACY_FLOW),
        "mock·시험 후보 선택" to listOf(DevEntry.CANDIDATES, DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_POSTURE),
        "자세 편차 표시" to listOf(DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "판정 방식 표시" to listOf(DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "목표 출처 표시" to listOf(DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "흑백·모서리 가림 효과 시험" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.MASK_COMPARE),
        "가림 방식 비교·다른 앱 위 시험" to listOf(DevEntry.MASK_COMPARE),
        "개입 확인 시트 시험" to listOf(DevEntry.INTERVENTION_FINAL),
        "수락·거절·10분 뒤 재확인" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "일시정지·재개·오늘 개입 취소" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW, DevEntry.LEGACY_POSTURE),
        "화면 꺼짐 30분 종료 시험" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW, DevEntry.LEGACY_POSTURE),
        "가짜 시계 조정" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "가짜 A 상태와 세션 흐름" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW),
        "3D 자세 안내 시험" to listOf(DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL, DevEntry.CANDIDATES),
        "명령·상태·진단 로그" to listOf(DevEntry.INTERVENTION_FINAL, DevEntry.LEGACY_FLOW, DevEntry.LEGACY_DEV_MODE),
        "시험 후보와 실제 후보의 명확한 구분" to listOf(DevEntry.CANDIDATES, DevEntry.GUIDE_3D, DevEntry.INTERVENTION_FINAL)
    )
}
