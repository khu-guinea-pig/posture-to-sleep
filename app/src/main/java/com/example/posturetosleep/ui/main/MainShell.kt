package com.example.posturetosleep.ui.main

import android.content.Context
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable
import com.example.posturetosleep.ui.design.TabBarView
import com.example.posturetosleep.ui.home.ParticipantInfoSource
import com.example.posturetosleep.ui.nav.AppNavigator
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.AppTab
import com.example.posturetosleep.ui.nav.RouteNavigator
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore

/**
 * 하단 탭 3개(홈·기록·설정) 틀(3단계, 레퍼런스 6·12번).
 * - 7단계: 탭을 따로 들고 있지 않고 Activity의 **공유** [navigator] 맨 아래 탭 경로를 그린다. 경로 목록만 저장하면
 *   회전 뒤 같은 탭이 된다. 탭을 누르면 [AppNavigator.selectTab], 하위 화면은 [routes]로 경로를 연다.
 * - 뒤로 가기는 Activity가 [AppNavigator.back]으로 처리한다(기록·설정 탭 → 홈, 홈 → 두 번 눌러 종료).
 * - 아래 내비게이션 바 높이는 탭 바가 맡고, 탭 화면에는 아래 여백 없이 넘긴다(두 번 비지 않게).
 */
class MainShell(
    private val context: Context,
    store: BedtimeSettingsStore,
    info: ParticipantInfoSource,
    target: TargetPostureSource,
    private val navigator: AppNavigator,
    routes: RouteNavigator,
    measurementStartedAt: () -> String? = { null }
) {
    private val home = HomeDashboardScreen(context, store, info, target,
        onEditBedtime = { routes.go(AppRoute.EditSleepSchedule) },
        onOpenSettings = { navigator.selectTab(AppTab.SETTINGS) },
        onOpenCandidates = { routes.go(AppRoute.CandidateList) },
        measurementStartedAt = measurementStartedAt)
    private val records = RecordsScreen(context) { navigator.selectTab(AppTab.SETTINGS) }
    private val settings = SettingsScreen(context, store, info, routes)
    private val container = FrameLayout(context)
    private val tabBar = TabBarView(context) { navigator.selectTab(it) }

    val root: View = object : LinearLayout(context) {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            showTab(navigator.currentTab ?: AppTab.HOME) // 수정 화면 등에서 돌아오면 최신 값으로 다시 그린다
            requestApplyInsets()
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Palette.BACKGROUND)
        addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(tabBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            tabBar.setPadding(bars.left, 0, bars.right, bars.bottom)
            val forContent = WindowInsets.Builder(insets)
                .setInsets(WindowInsets.Type.systemBars(), Insets.of(bars.left, bars.top, bars.right, 0))
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(0, 0, 0, 0))
                .build()
            container.dispatchApplyWindowInsets(forContent)
            WindowInsets.CONSUMED
        }
    }

    /** 마지막으로 그린 탭. 다른 탭에서 들어오면 스크롤을 맨 위로, 같은 탭(하위 화면에서 돌아옴)이면 위치 유지. */
    private var lastTab: AppTab? = null

    /** [tab]의 첫 화면을 그린다. 어느 탭인지는 공유 navigator가 정한다. */
    fun showTab(tab: AppTab) {
        container.removeAllViews()
        val view = when (tab) {
            AppTab.RECORDS -> records.also { it.render() }.root
            AppTab.SETTINGS -> settings.also { it.render() }.root
            AppTab.HOME -> home.also { it.render() }.root
        }
        if (lastTab != tab) view.scrollTo(0, 0)
        lastTab = tab
        container.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        tabBar.select(tab)
        // 선택 색이 바뀐 뒤 아이콘을 다시 붙여 같은 색으로 맞춘다(TabBarView.setIcon이 그때 글자색으로 칠함)
        for (t in AppTab.entries) tabBar.setIcon(t, LineIconDrawable.create(context, iconOf(t)))
    }

    private fun iconOf(tab: AppTab) = when (tab) {
        AppTab.HOME -> LineIconDrawable.Icon.HOME
        AppTab.RECORDS -> LineIconDrawable.Icon.RECORDS
        AppTab.SETTINGS -> LineIconDrawable.Icon.SETTINGS
    }
}
