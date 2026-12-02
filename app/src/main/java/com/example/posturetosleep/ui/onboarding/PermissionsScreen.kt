package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignKit.BadgeKind
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 5. 권한 설정(레퍼런스 5번, 진행 4 / 5).
 * - 항목은 문서·역할 기준([PermissionItem]). "사용량 접근"은 넣지 않는다(11-29 결정).
 * - 상태·요청은 [source]. "허용 필요"인 항목만 설정 버튼을 보인다. 시스템 창 결과가 오면 다시 그린다.
 * - 등록 전에 [PermissionRules.REQUIRED_FOR_REGISTRATION]을 모두 갖춰야 한다(동작 센서 제외). 확인은 [OnboardingHost]가 한다.
 * - 흑백은 앱이 요청할 수 없어 연구자에게 연결을 요청하라고 안내한다.
 * - [errorMessage]: 등록 실패(네트워크 등) 안내. 다시 누르면 다시 시도한다.
 */
class PermissionsScreen(
    context: Context,
    private val source: PermissionStatusSource,
    private val step: Pair<Int, Int>?,
    private val errorMessage: String?,
    private val onBack: (() -> Unit)?,
    /** 아래 버튼 글자. 온보딩은 "계속하기", 설정에서 볼 때는 "확인"(3단계). */
    private val buttonLabel: String = "계속하기",
    private val onContinue: () -> Unit
) {
    private val c = context
    private val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack, step))
            addView(DesignKit.screenTitle(c, "권한 설정", "연구 참여와 개입 기능을 위해 아래 권한이 필요해요."))
            addView(DesignKit.card(c).apply { addView(list) }, DesignKit.cardParams(c))
            addView(DesignKit.infoNote(c, "동작 센서를 뺀 모든 항목을 설정해야 등록할 수 있어요. " +
                "위치 권한이 '항상 허용'이 아니면 측정이 기록되지 않아요."))
            errorMessage?.let {
                addView(DesignKit.text(c, it, DesignTokens.Type.LABEL, Palette.DANGER, bold = true).apply {
                    setPadding(0, DesignTokens.dp(c, 12f), 0, 0)
                })
            }
            addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
            addView(DesignKit.primaryButton(c, buttonLabel) { onContinue() }, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, page)
        source.setOnChanged { render() }
        render()
    }

    /** 권한 상태를 다시 그린다(설정 화면에서 돌아왔을 때 등). */
    fun render() {
        list.removeAllViews()
        PermissionItem.entries.forEachIndexed { i, item ->
            if (i > 0) list.addView(DesignKit.divider(c))
            list.addView(row(item, source.status(item)))
        }
    }

    private fun row(item: PermissionItem, state: PermissionState): View {
        val badge = DesignKit.statusBadge(c, state.label, when (state) {
            PermissionState.GRANTED -> BadgeKind.OK
            PermissionState.NEEDED -> BadgeKind.NEEDED
            else -> BadgeKind.NEUTRAL
        })
        val trailing = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(badge)
            // 집 위치는 저장한 뒤에도 바꿀 수 있다(이사·잘못 저장).
            val changeHome = item == PermissionItem.HOME_LOCATION && state == PermissionState.GRANTED
            if (state == PermissionState.RESEARCHER_GRANT) {
                addView(DesignKit.text(c, "연구자에게 연결을 요청하세요", DesignTokens.Type.CAPTION, Palette.PRIMARY, bold = true).apply {
                    setPadding(0, DesignTokens.dp(c, 6f), 0, 0)
                })
            }
            if (state == PermissionState.NEEDED || changeHome) {
                addView(DesignKit.text(c, if (changeHome) "변경" else "설정", DesignTokens.Type.CAPTION, Palette.PRIMARY, bold = true).apply {
                    setPadding(0, DesignTokens.dp(c, 6f), 0, 0)
                    isClickable = true
                    contentDescription = "${item.title} 설정"
                    setOnClickListener { if (source.request(item)) render() }
                })
            }
        }
        // 설정 화면에서 누를 순서를 항목 아래에 남겨 둔다(안내 창을 닫은 뒤에도 다시 볼 수 있게).
        val subtitle = if (item.settingsSteps.isEmpty() || state == PermissionState.GRANTED) item.description
            else item.description + "\n설정: " + item.settingsSteps.joinToString(" > ")
        return DesignKit.listRow(c, item.title, subtitle, leading = LineIconView(c, iconOf(item)), trailing = trailing)
    }

    private fun iconOf(item: PermissionItem) = when (item) {
        PermissionItem.LOCATION -> LineIconView.Icon.LOCATION
        PermissionItem.HOME_LOCATION -> LineIconView.Icon.HOME
        PermissionItem.NOTIFICATIONS -> LineIconView.Icon.BELL
        PermissionItem.OVERLAY -> LineIconView.Icon.LAYERS
        PermissionItem.GRAYSCALE -> LineIconView.Icon.CONTRAST
        PermissionItem.MOTION -> LineIconView.Icon.MOTION
        PermissionItem.BATTERY -> LineIconView.Icon.BATTERY
    }
}
