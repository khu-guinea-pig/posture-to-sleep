package com.example.posturetosleep.ui.main

import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.settings.BedtimeSettings
import java.time.DayOfWeek

/** 앱이 지금 어느 흐름에 있는지(저장·복원용, 7단계). */
enum class AppPhase(val key: String) {
    ONBOARDING("onboarding"),
    MAIN("main");

    companion object {
        fun fromKey(key: String?): AppPhase? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Activity가 다시 만들어질 때 Bundle에 담을 값(문자열·숫자만, View 없음). 순수 데이터.
 * - 경로는 [AppRoute.key] 목록(`AppNavigator.save()`)으로 담는다.
 * - 입력 중 값: 참여자 ID 문자열, 수면 일정([StateCodec.encodeBedtime]), 후보 목록에서 보고 있는 후보 ID.
 * 세션·이벤트·서버 값은 담지 않는다(A·C 소유). 시험 상태도 담지 않는다(구성 변경 동안 [RetainedUiState]로만 유지).
 */
data class SavedUiState(
    val phase: AppPhase,
    val onboardingRoutes: List<String> = emptyList(),
    val mainRoutes: List<String> = emptyList(),
    val participantIdDraft: String? = null,
    val bedtimeDraft: String? = null,
    val candidateFocus: String? = null
) {
    /** Bundle에 옮기기 쉬운 값(String, ArrayList<String>)만 담은 Map. */
    fun toMap(): Map<String, Any> = buildMap {
        put(K_PHASE, phase.key)
        put(K_ONBOARDING, ArrayList(onboardingRoutes))
        put(K_MAIN, ArrayList(mainRoutes))
        participantIdDraft?.let { put(K_ID, it) }
        bedtimeDraft?.let { put(K_BEDTIME, it) }
        candidateFocus?.let { put(K_FOCUS, it) }
    }

    companion object {
        const val K_PHASE = "ui.phase"
        const val K_ONBOARDING = "ui.onboarding.routes"
        const val K_MAIN = "ui.main.routes"
        const val K_ID = "ui.draft.participantId"
        const val K_BEDTIME = "ui.draft.bedtime"
        const val K_FOCUS = "ui.candidate.focus"
        val STRING_KEYS = listOf(K_PHASE, K_ID, K_BEDTIME, K_FOCUS)
        val LIST_KEYS = listOf(K_ONBOARDING, K_MAIN)

        /** [toMap]의 반대. 단계가 없거나 형식이 다르면 null(깨진 값 → 새로 시작). */
        fun fromMap(map: Map<String, Any?>): SavedUiState? {
            val phase = AppPhase.fromKey(map[K_PHASE] as? String) ?: return null
            fun list(k: String): List<String> = (map[k] as? List<*>)?.filterIsInstance<String>().orEmpty()
            return SavedUiState(
                phase = phase,
                onboardingRoutes = list(K_ONBOARDING),
                mainRoutes = list(K_MAIN),
                participantIdDraft = map[K_ID] as? String,
                bedtimeDraft = map[K_BEDTIME] as? String,
                candidateFocus = map[K_FOCUS] as? String
            )
        }
    }
}

/** 저장 값 변환과 복원 판단. Android 의존 없음(2차에서 Bundle과 연결). */
object StateCodec {
    private const val COMMON = "common"
    private const val WAKE = "wake"

    /**
     * 입력 중 수면 일정 → 문자열. 예: "common=23:30;wake=07:00;FRIDAY=02:00". 비어 있는 값은 넣지 않는다.
     * 저장소에 저장하지 않은 입력 중 값(draft)만 담는다. 저장된 값은 저장소에 있다.
     */
    fun encodeBedtime(s: BedtimeSettings): String = buildList {
        s.commonBedtime?.let { add("$COMMON=${BedtimeSettings.format(it)}") }
        s.wakeTime?.let { add("$WAKE=${BedtimeSettings.format(it)}") }
        for (day in DayOfWeek.entries) s.weekdayBedtimes[day]?.let { add("${day.name}=${BedtimeSettings.format(it)}") }
    }.joinToString(";")

    /** [encodeBedtime]의 반대. 알 수 없거나 잘못된 항목은 버린다(복원 실패로 앱이 멈추지 않게). */
    fun decodeBedtime(text: String?): BedtimeSettings {
        var result = BedtimeSettings()
        if (text.isNullOrBlank()) return result
        for (part in text.split(';')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            val name = part.substring(0, i)
            val time = BedtimeSettings.parse(part.substring(i + 1)) ?: continue
            result = when (name) {
                COMMON -> result.copy(commonBedtime = time)
                WAKE -> result.copy(wakeTime = time)
                else -> DayOfWeek.entries.firstOrNull { it.name == name }?.let { result.withWeekday(it, time) } ?: result
            }
        }
        return result
    }

    /**
     * 복원할 흐름. 저장된 흐름이 메인이어도 온보딩 진행값이 완료가 아니면 온보딩으로 돌아간다
     * (프로세스 종료로 메모리 저장소가 비었을 때 빈 홈을 보여 주지 않게).
     */
    fun phaseToRestore(saved: SavedUiState?, onboardingComplete: Boolean): AppPhase = when {
        saved == null -> if (onboardingComplete) AppPhase.MAIN else AppPhase.ONBOARDING
        saved.phase == AppPhase.MAIN && !onboardingComplete -> AppPhase.ONBOARDING
        else -> saved.phase
    }

    /**
     * 저장된 경로 목록 중 되살릴 것. 모르는 경로와(디버그가 아니면) 개발자 경로는 버린다.
     * `AppNavigator.restore`와 같은 규칙이며, 복원 전에 확인할 때 쓴다.
     */
    fun routesToRestore(keys: List<String>, allowDevRoutes: Boolean): List<AppRoute> =
        keys.mapNotNull { AppRoute.fromKey(it) }.filter { allowDevRoutes || !it.devOnly }

    /** 메인(탭 이후) 화면으로 되살릴 수 있는 경로. 온보딩·스플래시·개입 상태 경로는 메인 기록에 두지 않는다. */
    private fun isMainRoute(r: AppRoute): Boolean = r.onboardingStep == null &&
        r != AppRoute.Splash && r != AppRoute.InterventionGuiding && r != AppRoute.InterventionObscuring

    /**
     * 저장된 메인 기록 → 되살릴 기록.
     * - 모르는 경로, 온보딩·스플래시·개입 경로, (디버그가 아니면) 개발자 경로를 버린다.
     * - 탭 첫 화면은 맨 아래 하나만 둔다(`AppNavigator.selectTab`은 기록을 비우고 탭을 맨 아래에 둔다).
     * - 맨 아래가 탭이 아니면 홈을 붙인다. 남는 것이 없으면 [홈].
     */
    fun sanitizeMain(keys: List<String>, allowDevRoutes: Boolean): List<AppRoute> {
        val routes = routesToRestore(keys, allowDevRoutes).filter { isMainRoute(it) }
        val root = routes.firstOrNull()?.takeIf { it.tab != null } ?: AppRoute.Home
        val rest = routes.dropWhile { it == root && it.tab != null }.filter { it.tab == null }
        return listOf(root) + rest
    }

    /** 저장된 온보딩 기록 → 되살릴 기록. 스플래시와 온보딩 단계 경로만 남긴다. 남는 것이 없으면 [스플래시]. */
    fun sanitizeOnboarding(keys: List<String>): List<AppRoute> {
        val routes = keys.mapNotNull { AppRoute.fromKey(it) }.filter { it == AppRoute.Splash || it.onboardingStep != null }
        return routes.ifEmpty { listOf(AppRoute.Splash) }
    }
}
