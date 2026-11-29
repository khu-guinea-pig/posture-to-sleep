package com.example.posturetosleep.ui.nav

/**
 * 화면 이동 기록. Android에 의존하지 않는 순수 로직이다(화면 View를 만들지도, 상태를 소유하지도 않는다).
 *
 * 규칙
 * - [push]: 새 화면을 위에 쌓는다. 같은 화면이 맨 위에 있으면 다시 쌓지 않는다.
 * - [back]: 맨 위를 내린다. 첫 화면이면 false(앱 종료 여부는 Activity가 정한다: 두 번 눌러 종료 등).
 *   단, 홈이 아닌 탭의 첫 화면에서는 홈으로 간다(기존 "내 프로필 → 홈" 동작과 같음).
 * - [selectTab]: 탭의 첫 화면만 남긴다(탭을 바꾸면 그 탭의 첫 화면부터).
 * - [resetTo]: 기록을 지우고 한 화면만 남긴다(온보딩 완료 → 홈 등).
 * - [save]/[restore]: 경로 [AppRoute.key] 목록으로 저장·복원한다. 화면 회전 대응(7단계)에서
 *   `Bundle.putStringArrayList`로 담는다. 개발자 화면은 [restore]의 `allowDevRoutes`가 false면 버린다.
 */
/**
 * 화면이 다른 화면을 열 때 쓰는 연결 지점(7단계). View가 아니라 **경로**로 연다 → 경로 목록만 저장하면 화면 회전 뒤
 * 같은 화면을 다시 만들 수 있다. 구현은 Activity가 한다([AppNavigator.push]·뒤로 가기 규칙).
 */
interface RouteNavigator {
    fun go(route: AppRoute)
    fun back()
}

class AppNavigator(start: AppRoute = AppRoute.Splash) {
    private val stack = ArrayDeque<AppRoute>().apply { addLast(start) }

    /** 화면이 바뀔 때 알림(맨 위 경로). View 교체는 받는 쪽이 한다. */
    var listener: ((AppRoute) -> Unit)? = null

    val current: AppRoute get() = stack.last()
    val depth: Int get() = stack.size
    val history: List<AppRoute> get() = stack.toList()

    /** 지금 화면이 속한 탭(탭 첫 화면 위에 쌓인 화면이면 그 아래 탭). 탭 밖(온보딩 등)이면 null. */
    val currentTab: AppTab? get() = stack.lastOrNull { it.tab != null }?.tab

    fun push(route: AppRoute) {
        if (current == route) return
        stack.addLast(route)
        notifyChanged()
    }

    /** @return 화면이 바뀌었으면 true. 첫 화면이라 더 갈 곳이 없으면 false. */
    fun back(): Boolean {
        if (stack.size > 1) {
            stack.removeLast()
            notifyChanged()
            return true
        }
        val tab = current.tab
        if (tab != null && tab != AppTab.HOME) {
            resetTo(AppRoute.Home)
            return true
        }
        return false
    }

    fun selectTab(tab: AppTab) {
        if (stack.size == 1 && current == tab.root) return
        stack.clear()
        stack.addLast(tab.root)
        notifyChanged()
    }

    fun resetTo(route: AppRoute) {
        stack.clear()
        stack.addLast(route)
        notifyChanged()
    }

    /** 맨 위를 바꾼다(기록 길이 유지). 온보딩에서 다음 단계로 넘어갈 때 뒤로 가기로 돌아오지 않게 할 때 쓴다. */
    fun replace(route: AppRoute) {
        stack.removeLast()
        stack.addLast(route)
        notifyChanged()
    }

    fun save(): ArrayList<String> = ArrayList(stack.map { it.key })

    /**
     * 저장한 기록을 되살린다. 모르는 경로와(허용하지 않으면) 개발자 화면은 버린다.
     * 남는 것이 없으면 [fallback] 한 화면으로.
     * @return 되살린 화면 수(버린 것 제외)
     */
    fun restore(keys: List<String>?, allowDevRoutes: Boolean, fallback: AppRoute = AppRoute.Splash): Int {
        val routes = keys.orEmpty()
            .mapNotNull { AppRoute.fromKey(it) }
            .filter { allowDevRoutes || !it.devOnly }
        stack.clear()
        if (routes.isEmpty()) stack.addLast(fallback) else routes.forEach { stack.addLast(it) }
        notifyChanged()
        return routes.size
    }

    private fun notifyChanged() {
        listener?.invoke(current)
    }
}
