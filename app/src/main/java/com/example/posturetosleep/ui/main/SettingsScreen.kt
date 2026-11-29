package com.example.posturetosleep.ui.main

import android.content.Context
import android.view.View
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.dev.DevMenuModel
import com.example.posturetosleep.ui.dev.DevMenuScreen
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable
import com.example.posturetosleep.ui.home.ParticipantInfoSource
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.home.ProfileScreen
import com.example.posturetosleep.ui.home.phaseLabel
import com.example.posturetosleep.ui.onboarding.PermissionStatusSource
import com.example.posturetosleep.ui.onboarding.PermissionsScreen
import com.example.posturetosleep.ui.onboarding.SplashScreen
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore

/**
 * 설정 탭(3단계). 예전 "내 프로필"의 내용(참여자 ID, 목표 시간)을 옮겼다.
 * - 참여자 정보: ID와 등록 상태(예: "P001 · 서버 등록 연결 전"), 실험 단계(연결 전이면 "상태 확인 전")
 * - 수면 일정: 요약 + 수정(2단계 화면)
 * - 권한 상태: 2단계 권한 화면을 "확인" 버튼으로 다시 씀
 * - 앱 정보
 * - 개발자 모드: **디버그 빌드에서만, 맨 아래 한 줄만**(11-29·6단계 결정). 개발자 메뉴(DevMenuScreen)에서 새 시험과 이전 시험을 연다.
 */
class SettingsScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val info: ParticipantInfoSource,
    private val permissions: PermissionStatusSource,
    private val navigator: ParticipantNavigator
) {
    private val c = context
    private val content = DesignKit.page(c)
    val root: View = DesignKit.scrollPage(c, content)

    fun render() {
        content.removeAllViews()
        content.addView(DesignKit.screenTitle(c, "설정").apply {
            setPadding(0, DesignTokens.dp(c, 20f), 0, DesignTokens.dp(c, 16f))
        })

        content.addView(DesignKit.sectionTitle(c, "참여자 정보"))
        content.addView(DesignKit.card(c).apply {
            addView(valueRow("참여자 ID", info.participantId() ?: "등록 정보 없음"))
            addView(DesignKit.divider(c))
            addView(valueRow("실험 단계", phaseLabel(info.experimentPhase())))
        }, DesignKit.cardParams(c))

        content.addView(DesignKit.sectionTitle(c, "수면 일정"))
        val s = store.load()
        content.addView(DesignKit.card(c).apply {
            addView(DesignKit.listRow(c, "목표 취침·기상 시각", scheduleSummary(s),
                leading = LineIconDrawable.view(c, LineIconDrawable.Icon.CLOCK)) { navigator.editBedtime() })
        }, DesignKit.cardParams(c))

        content.addView(DesignKit.sectionTitle(c, "권한"))
        content.addView(DesignKit.card(c).apply {
            addView(DesignKit.listRow(c, "권한 상태", "위치·알림·다른 앱 위 표시·흑백 설정",
                leading = LineIconDrawable.view(c, LineIconDrawable.Icon.SHIELD)) {
                navigator.open(PermissionsScreen(c, permissions, step = null, errorMessage = null,
                    onBack = { navigator.back() }, buttonLabel = "확인") { navigator.back() }.root)
            })
        }, DesignKit.cardParams(c))

        content.addView(DesignKit.sectionTitle(c, "앱 정보"))
        content.addView(DesignKit.card(c).apply {
            addView(valueRow("앱", SplashScreen.APP_NAME))
            addView(DesignKit.divider(c))
            addView(valueRow("버전", appVersion()))
        }, DesignKit.cardParams(c))

        // 6단계: 디버그 빌드에서만 "개발자 모드" 한 줄. 새 시험·이전 시험은 모두 개발자 메뉴([DevMenuScreen]) 안에서 연다.
        if (DevMenuModel.visible(ProfileScreen.isDebugBuild(c))) {
            content.addView(DesignKit.sectionTitle(c, "개발자"))
            content.addView(DesignKit.card(c).apply {
                addView(DesignKit.listRow(c, "개발자 모드", "디버그 빌드 전용 시험·진단",
                    leading = LineIconDrawable.view(c, LineIconDrawable.Icon.CODE, Palette.TEXT)) {
                    navigator.open(DevMenuScreen(c, store, navigator).root)
                })
            }, DesignKit.cardParams(c))
        }
    }

    private fun valueRow(title: String, value: String) = DesignKit.listRow(c, title,
        trailing = DesignKit.text(c, value, DesignTokens.Type.LABEL, Palette.SUBTEXT))

    private fun scheduleSummary(s: BedtimeSettings): String {
        val bed = s.commonBedtime ?: return "설정 전"
        val wake = s.wakeTime ?: return "설정 전"
        val days = if (s.weekdayBedtimes.isEmpty()) "" else " · 요일별 ${s.weekdayBedtimes.size}개"
        return "취침 ${BedtimeSettings.formatBedtime(bed)} · 기상 ${BedtimeSettings.format(wake)}$days"
    }

    private fun appVersion(): String = runCatching {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName
    }.getOrNull() ?: "-"
}
