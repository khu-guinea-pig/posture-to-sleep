package com.example.posturetosleep.ui.main

import android.content.Context
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.ui.candidate.CandidateListScreen
import com.example.posturetosleep.ui.candidate.CandidateRepository
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable
import com.example.posturetosleep.ui.design.TabBarView
import com.example.posturetosleep.ui.home.ParticipantInfoSource
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.nav.AppNavigator
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.AppTab
import com.example.posturetosleep.ui.onboarding.PermissionStatusSource
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore

/**
 * 하단 탭 3개(홈·기록·설정) 틀(3단계, 레퍼런스 6·12번). 예전 [com.example.posturetosleep.ui.home.ParticipantShell]을 대신한다.
 * - 탭 이동은 [AppNavigator.selectTab], 탭 바는 [TabBarView].
 * - 뒤로 가기: 기록·설정 탭에서는 홈으로, 홈에서는 처리하지 않는다(앱의 두 번 눌러 종료로 넘김).
 * - 탭 안에서 여는 화면(수면 일정 수정·권한·개발자 모드)은 [navigator](MainActivity 기록)로 연다.
 * - 아래 내비게이션 바 높이는 탭 바가 맡고, 탭 화면에는 아래 여백 없이 넘긴다(두 번 비지 않게).
 */
class MainShell(
    private val context: Context,
    store: BedtimeSettingsStore,
    info: ParticipantInfoSource,
    permissions: PermissionStatusSource,
    target: TargetPostureSource,
    /** 일반 사용자 후보 경로(4단계). 지금은 [com.example.posturetosleep.ui.candidate.NotConnectedCandidates]. */
    candidates: CandidateRepository,
    navigator: ParticipantNavigator
) {
    private val tabs = AppNavigator(AppRoute.Home)
    private val home = HomeDashboardScreen(context, store, info, target,
        onEditBedtime = { navigator.editBedtime() }, onOpenSettings = { tabs.selectTab(AppTab.SETTINGS) },
        onOpenCandidates = { navigator.open(CandidateListScreen(context, candidates, navigator).root) })
    private val records = RecordsScreen(context) { tabs.selectTab(AppTab.SETTINGS) }
    private val settings = SettingsScreen(context, store, info, permissions, navigator)
    private val container = FrameLayout(context)
    private val tabBar = TabBarView(context) { tabs.selectTab(it) }

    val root: View = object : LinearLayout(context) {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            show(tabs.current) // 수정 화면 등에서 돌아오면 최신 값으로 다시 그린다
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

    init {
        tabs.listener = { show(it) }
    }

    /** @return 뒤로 가기를 여기서 처리했으면 true(기록·설정 → 홈). */
    fun handleBack(): Boolean = tabs.back()

    private fun show(route: AppRoute) {
        container.removeAllViews()
        val view = when (route) {
            AppRoute.Records -> records.also { it.render() }.root
            AppRoute.Settings -> settings.also { it.render() }.root
            else -> home.also { it.render() }.root
        }
        container.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val selected = route.tab ?: AppTab.HOME
        tabBar.select(selected)
        // 선택 색이 바뀐 뒤 아이콘을 다시 붙여 같은 색으로 맞춘다(TabBarView.setIcon이 그때 글자색으로 칠함)
        for (tab in AppTab.entries) tabBar.setIcon(tab, LineIconDrawable.create(context, iconOf(tab)))
    }

    private fun iconOf(tab: AppTab) = when (tab) {
        AppTab.HOME -> LineIconDrawable.Icon.HOME
        AppTab.RECORDS -> LineIconDrawable.Icon.RECORDS
        AppTab.SETTINGS -> LineIconDrawable.Icon.SETTINGS
    }
}
