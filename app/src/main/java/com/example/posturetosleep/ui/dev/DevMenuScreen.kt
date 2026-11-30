package com.example.posturetosleep.ui.dev

import android.content.Context
import android.content.pm.PackageManager
import android.view.Gravity
import android.view.View
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.home.DebugStatusSource
import com.example.posturetosleep.ui.home.NotConnectedDebugStatus
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.RouteNavigator

/**
 * 개발자 모드(6단계, 디버그 빌드 전용). 설정 탭 맨 아래 "개발자 모드" 한 줄로만 들어온다.
 * - 상태(열 때의 main·B 값, 읽기 전용)·권한(Manifest 기준)·빌드 정보
 * - 새 시험(최종 UI 기반)과 보존된 이전 시험을 한곳에서 연다. 이전 화면은 삭제·수정하지 않는다.
 * - 모든 시험은 각자 가짜 A·시험 후보를 쓰며 실제 사용자 데이터·AppState·서버·이벤트 기록과 격리된다.
 */
class DevMenuScreen(
    private val context: Context,
    /** 7단계: 시험 화면은 경로로 연다(회전 뒤 같은 시험 화면으로 돌아오게). 화면 생성은 AppScreens. */
    private val navigator: RouteNavigator,
    private val status: DebugStatusSource = NotConnectedDebugStatus
) {
    private val c = context
    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack = { navigator.back() }))
            addView(DesignKit.screenTitle(c, "개발자 모드"))
            addView(DesignKit.text(c, DevMenuModel.BANNER, DesignTokens.Type.CAPTION, Palette.WARNING, bold = true).apply {
                val p = DesignTokens.dp(c, 12f)
                setPadding(p, p, p, p)
                gravity = Gravity.CENTER
                background = DesignKit.roundRect(c, Palette.SURFACE, DesignTokens.Radius.BADGE).apply {
                    setStroke(DesignTokens.dp(c, 1.2f), Palette.WARNING)
                }
            }, DesignKit.cardParams(c))

            addView(DesignKit.sectionTitle(c, "상태 (열 때 값)"))
            addView(DesignKit.card(c).apply {
                val rows = listOf(
                    "앱 상태" to status.appState(), "트리거 조건" to status.triggerConditions(),
                    "최근 10초 조도 중앙값" to status.illuminanceMedian10s(), "자세 각도 차이" to status.postureAngleDiff(),
                    "자세 영역" to status.postureZone(), "가림 방식" to status.maskStatus()
                )
                rows.forEachIndexed { i, (label, value) ->
                    if (i > 0) addView(DesignKit.divider(c))
                    addView(valueRow(label, DevMenuModel.statusValue(value)))
                }
            }, DesignKit.cardParams(c))

            addView(DesignKit.sectionTitle(c, "권한 (실제 효과용)"))
            addView(DesignKit.card(c).apply {
                DevMenuModel.permissionRows(declaredPermissions(), grantedPermissions()).forEachIndexed { i, row ->
                    if (i > 0) addView(DesignKit.divider(c))
                    addView(valueRow(row.title, row.state))
                }
                addView(DesignKit.text(c, DevMenuModel.PERMISSION_NOTE,
                    DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply { setPadding(0, DesignTokens.dp(c, 8f), 0, 0) })
            }, DesignKit.cardParams(c))

            addView(DesignKit.sectionTitle(c, "빌드"))
            addView(DesignKit.card(c).apply {
                addView(valueRow("버전", appVersion()))
                addView(DesignKit.divider(c))
                addView(valueRow("빌드", "디버그"))
            }, DesignKit.cardParams(c))

            // 후보 준비 알림의 모양과 누른 뒤 이동(후보 목록)을 지금 확인한다. 실제 조건 판단·기록과는 무관하다.
            addView(DesignKit.outlineButton(c, "후보 준비 알림 미리 보기") {
                val shown = com.example.posturetosleep.ui.candidate.CandidateReadyNotifier.show(c)
                android.widget.Toast.makeText(c, if (shown) "알림을 보냈어요. 알림을 눌러 이동을 확인해 보세요." else "알림 권한이 없어요.",
                    android.widget.Toast.LENGTH_SHORT).show()
            }, DesignKit.buttonParams(c))

            for ((section, entries) in DevMenuModel.sections()) {
                addView(DesignKit.sectionTitle(c, section.title))
                addView(DesignKit.card(c).apply {
                    entries.forEachIndexed { i, e ->
                        if (i > 0) addView(DesignKit.divider(c))
                        addView(DesignKit.listRow(c, if (e.legacy) "${e.title} (이전)" else e.title, e.subtitle) { open(e) })
                    }
                }, DesignKit.cardParams(c))
            }
        }
        root = DesignKit.scrollPage(c, page)
    }

    private fun open(e: DevEntry) = navigator.go(routeOf(e))

    companion object {
        /** 메뉴 항목 → 개발자 경로(모두 devOnly). */
        fun routeOf(e: DevEntry): AppRoute = when (e) {
            DevEntry.INTERVENTION_FINAL -> AppRoute.DevInterventionTest
            DevEntry.CANDIDATES -> AppRoute.DevCandidateTest
            DevEntry.GUIDE_3D -> AppRoute.DevGuideTest
            DevEntry.LEGACY_FLOW -> AppRoute.DevFlowTest
            DevEntry.LEGACY_POSTURE -> AppRoute.DevPostureTest
            DevEntry.LEGACY_DEV_MODE -> AppRoute.DevLegacyMode
            DevEntry.MASK_COMPARE -> AppRoute.DevMaskTest
        }
    }

    private fun valueRow(title: String, value: String) = DesignKit.listRow(c, title,
        trailing = DesignKit.text(c, value, DesignTokens.Type.CAPTION, Palette.SUBTEXT))

    private fun declaredPermissions(): Set<String> = runCatching {
        c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toSet()
    }.getOrNull() ?: emptySet()

    private fun grantedPermissions(): Set<String> =
        DevMenuModel.PERMISSIONS.map { it.second }.filter { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()

    private fun appVersion(): String = runCatching {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName
    }.getOrNull() ?: "-"
}
