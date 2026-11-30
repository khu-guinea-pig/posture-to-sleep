package com.example.posturetosleep.ui.main

import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.session.InterventionDriver

/**
 * 화면 회전 등 **구성 변경 동안만** 살아 있는 객체를 넘기는 묶음(7단계, `Activity.onRetainNonConfigurationInstance`).
 * 프로세스가 종료되면 사라진다(그때는 Bundle의 경로만 복원, 알려진 한계).
 *
 * 규칙:
 * - View·Activity·Context를 넣지 않는다(누수 방지). 화면은 매번 새로 만들고 이 값으로 다시 구성한다.
 * - 일반 사용자 개입 상태([interventionDriver])와 개발자 시험 상태([devState])를 따로 둔다.
 * - 개발자 시험 상태는 그 시험 경로가 화면 기록에 남아 있는 동안만 유지한다([prune]). 뒤로 가기로 빠지면 버려서
 *   다시 열면 지금처럼 새 시험이 된다.
 */
class RetainedUiState {
    /**
     * 일반 사용자 개입 흐름의 driver(presenter·controller·judge). 같은 객체를 다시 쓰므로 회전 후에도 단계·가림 시작 시각·
     * 머리 방향이 이어지고, 복원 과정에서 명령(Accept·TargetPostureHeld·StageChanged·Pause·Resume)을 다시 보내지 않는다.
     * source([com.example.posturetosleep.ui.session.AppCoreInterventionSource])가 프로세스 단일 객체라 함께 넘겨도 누수가 없다.
     */
    var interventionDriver: InterventionDriver? = null

    private val devStates = mutableMapOf<String, Any>()

    /**
     * [route]의 개발자 시험 상태. 없으면 [create]로 만든다. 개발자 경로만 받는다(일반 경로 상태와 섞이지 않게).
     * 같은 시험의 하위 화면(예: 후보 시험의 미리보기)은 같은 묶음을 쓴다([groupOf]).
     */
    fun <T : Any> devState(route: AppRoute, create: () -> T): T {
        require(route.devOnly) { "developer test state only: ${route.key}" }
        @Suppress("UNCHECKED_CAST")
        return devStates.getOrPut(groupOf(route)) { create() } as T
    }

    fun hasDevState(route: AppRoute): Boolean = devStates.containsKey(groupOf(route))

    /** 화면 기록([stack])에 없는 시험 상태를 버린다. 화면을 닫거나 경로를 바꿀 때마다 부른다. */
    fun prune(stack: List<AppRoute>) {
        val alive = stack.filter { it.devOnly }.map { groupOf(it) }.toSet()
        devStates.keys.retainAll(alive)
    }

    val devStateCount: Int get() = devStates.size

    companion object {
        /** 같은 시험 묶음의 키. 후보 시험 미리보기는 후보 시험과 같은 시험 저장소를 쓴다. */
        fun groupOf(route: AppRoute): String = when (route) {
            is AppRoute.DevCandidatePreview -> AppRoute.DevCandidateTest.key
            else -> route.key
        }
    }
}
