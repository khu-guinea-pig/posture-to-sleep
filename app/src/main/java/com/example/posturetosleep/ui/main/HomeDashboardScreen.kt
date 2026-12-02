package com.example.posturetosleep.ui.main

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable
import com.example.posturetosleep.ui.home.ParticipantInfoSource
import com.example.posturetosleep.ui.home.phaseLabel
import com.example.posturetosleep.ui.onboarding.ExperimentSchedule
import com.example.posturetosleep.ui.onboarding.ExperimentScheduleCard
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime

/**
 * 홈 대시보드(레퍼런스 6번).
 * - 숫자로 보여 주는 것은 **기기에 저장한 수면 일정**뿐이다(목표 취침·판단 시작·기상, [HomeSummary]).
 * - 실험 단계·진행 일수·목표 자세·목표 달성은 연결 전이라 "상태 확인 전"·"준비 중"으로 보여 준다(가짜 수치 없음).
 */
class HomeDashboardScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val info: ParticipantInfoSource,
    private val target: TargetPostureSource,
    private val onEditBedtime: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onOpenCandidates: () -> Unit,
    /** 실험 일정 카드의 기준. main `LocalSettings.measurementStartedAt`(없으면 오늘 기준). */
    private val measurementStartedAt: () -> String? = { null },
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(SleepWindows.ZONE) }
) {
    private val content = DesignKit.page(context)
    val root: View = DesignKit.scrollPage(context, content)

    /** 화면에 다시 보일 때마다 최신 값으로 그린다. */
    fun render() {
        val c = context
        content.removeAllViews()
        val summary = HomeSummary.from(store.load(), clock())

        // 날짜 + 설정 아이콘
        content.addView(FrameLayout(c).apply {
            setPadding(0, DesignTokens.dp(c, 12f), 0, 0)
            addView(DesignKit.text(c, summary.todayLabel, DesignTokens.Type.LABEL, Palette.SUBTEXT),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL))
            addView(ImageView(c).apply {
                setImageDrawable(LineIconDrawable.create(c, LineIconDrawable.Icon.SETTINGS, 24f, Palette.TEXT))
                contentDescription = "설정"
                val p = DesignTokens.dp(c, 12f)
                setPadding(p, p, p, p)
                isClickable = true
                setOnClickListener { onOpenSettings() }
            }, FrameLayout.LayoutParams(DesignTokens.dp(c, DesignTokens.Size.TOUCH_MIN), DesignTokens.dp(c, DesignTokens.Size.TOUCH_MIN),
                Gravity.END or Gravity.CENTER_VERTICAL))
        })
        content.addView(DesignKit.text(c, "오늘도 편안한 밤을\n준비해요.", 24f, bold = true).apply {
            setPadding(0, DesignTokens.dp(c, 4f), 0, DesignTokens.dp(c, 20f))
        })

        // 자세 후보가 준비됐는데 아직 직접 고르지 않았으면 안내(누르면 후보 목록)
        if (target.candidatesReady()) {
            content.addView(DesignKit.card(c).apply {
                addView(DesignKit.text(c, "자세 후보가 준비됐어요", DesignTokens.Type.BODY, Palette.PRIMARY, bold = true))
                addView(DesignKit.listRow(c, "목표 자세 고르기", "고르지 않으면 가장 자주 쓴 자세로 진행해요.",
                    leading = LineIconDrawable.view(c, LineIconDrawable.Icon.BED)) { onOpenCandidates() })
            }, DesignKit.cardParams(c))
        }

        content.addView(targetCard(summary), DesignKit.cardParams(c))

        // 실험 진행 현황: 단계(main AppState·단계 캐시), 진행 일수는 준비 중
        content.addView(DesignKit.card(c).apply {
            addView(DesignKit.text(c, "실험 진행 현황", DesignTokens.Type.BODY, bold = true))
            val phase = info.experimentPhase()
            addView(DesignKit.text(c, phaseLabel(phase), DesignTokens.Type.LABEL,
                if (phase != null) Palette.TEXT else Palette.FAINT).apply { setPadding(0, DesignTokens.dp(c, 6f), 0, 0) })
            addView(DesignKit.text(c, "진행 일수 준비 중", DesignTokens.Type.CAPTION, Palette.FAINT))
        }, DesignKit.cardParams(c))

        // 실험 일정(실험 안내 3쪽과 같은 카드). 측정 시작일이 없으면 오늘 기준.
        val today = clock().toLocalDate()
        val schedule = ExperimentSchedule.from(measurementStartedAt(), clock().zone, today)
        content.addView(ExperimentScheduleCard.create(c, schedule, today, title = "실험 일정").apply {
            if (!schedule.fromStartDate) addView(DesignKit.text(c, "측정 시작 전이라 오늘 기준으로 보여 드려요.",
                DesignTokens.Type.CAPTION, Palette.FAINT).apply { setPadding(0, DesignTokens.dp(c, 10f), 0, 0) })
        }, DesignKit.cardParams(c))

        // 목표 자세(main selectedTarget) · 목표 시간 내 취침(집계 기준 미정)
        content.addView(DesignKit.card(c).apply {
            // 누르면 후보 목록(4단계). 시험 후보 선택은 여기에 반영하지 않는다.
            addView(DesignKit.listRow(c, "목표 자세", target.selectedLabel() ?: "선택 전 · 후보 준비 중",
                leading = LineIconDrawable.view(c, LineIconDrawable.Icon.BED)) { onOpenCandidates() })
            addView(DesignKit.divider(c))
            addView(DesignKit.listRow(c, "목표 시간 내 취침", info.achievementSummary() ?: "집계 준비 중",
                leading = LineIconDrawable.view(c, LineIconDrawable.Icon.CHECK_CIRCLE)))
        }, DesignKit.cardParams(c))
    }

    /** 짙은 남색 "오늘의 목표 취침" 카드(로컬 수면 일정 값만). */
    private fun targetCard(s: HomeSummary): View = DesignKit.card(context, DesignKit.CardStyle.NIGHT).apply {
        val c = context
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(c).apply {
                setImageDrawable(LineIconDrawable.create(c, LineIconDrawable.Icon.CLOCK, 18f, Palette.ON_NIGHT_SUB))
            })
            addView(DesignKit.text(c, if (s.isSet) "${s.cardTitle} · ${s.targetDate}" else s.cardTitle,
                DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB).apply {
                setPadding(DesignTokens.dp(c, 6f), 0, 0, 0)
            })
        })
        if (!s.isSet) {
            addView(DesignKit.text(c, "설정 전", 32f, Palette.ON_NIGHT_SUB, bold = true).apply {
                setPadding(0, DesignTokens.dp(c, 8f), 0, DesignTokens.dp(c, 8f))
            })
            addView(DesignKit.text(c, "수면 일정 설정 ›", DesignTokens.Type.LABEL, Palette.ON_NIGHT, bold = true).apply {
                isClickable = true
                setOnClickListener { onEditBedtime() }
            })
            return@apply
        }
        addView(DesignKit.text(c, s.targetTime!!, DesignTokens.Type.DISPLAY, Palette.ON_NIGHT, bold = true).apply {
            includeFontPadding = false
            setPadding(0, DesignTokens.dp(c, 10f), 0, DesignTokens.dp(c, 6f))
        })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(DesignKit.text(c, "취침 판단 ${s.triggerStart}부터", DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB).apply {
                maxLines = 1
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(DesignKit.text(c, "기상 ${s.wake}", DesignTokens.Type.CAPTION, Palette.ON_NIGHT).apply {
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                val h = DesignTokens.dp(c, 10f)
                setPadding(h, DesignTokens.dp(c, 4f), h, DesignTokens.dp(c, 4f))
                background = DesignKit.roundRect(c, Palette.NIGHT_SURFACE, DesignTokens.Radius.BADGE)
            })
        })
        addView(DesignKit.text(c, if (s.inWindow) "지금은 취침 준비 시간이에요." else "목표 시간 수정 ›",
            DesignTokens.Type.CAPTION, Palette.ON_NIGHT_SUB).apply {
            setPadding(0, DesignTokens.dp(c, 12f), 0, 0)
            if (!s.inWindow) { isClickable = true; setOnClickListener { onEditBedtime() } }
        })
    }
}
