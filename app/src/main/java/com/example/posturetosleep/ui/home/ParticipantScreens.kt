package com.example.posturetosleep.ui.home

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.example.posturetosleep.R
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindow
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 화면 이동(MainActivity의 뒤로 가기 기록을 쓴다). */
interface ParticipantNavigator {
    /** 새 화면을 연다(뒤로 가기로 돌아올 수 있음). */
    fun open(view: View)
    fun back()
    /** 목표 시간 수정 화면. */
    fun editBedtime()
    /** 개발자 모드 시험 화면들. */
    fun openInterventionFlowTest()
    fun openPostureEffectTest()
}

private val DATE = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREAN)
private val DATE_TIME = DateTimeFormatter.ofPattern("M월 d일 (E) HH:mm", Locale.KOREAN)

/** 홈: 다음 목표 취침 시각을 가장 크게, 날짜·기상 시각, 실험 상태, 목표 시간 수정. */
class HomeScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val info: ParticipantInfoSource,
    private val navigator: ParticipantNavigator,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(SleepWindows.ZONE) }
) {
    private val content = ParticipantStyle.page(context)
    val root: View = ScrollView(context).apply {
        isFillViewport = true
        addView(content)
    }

    /** 화면에 다시 보일 때마다 최신 설정으로 그린다. */
    fun render() {
        content.removeAllViews()
        val c = context
        content.addView(ParticipantStyle.text(c, "홈", 26f, bold = true).apply {
            setPadding(0, 0, 0, ParticipantStyle.dp(c, 16f))
        })

        val settings = store.load()
        val window = if (settings.isComplete) SleepWindows.next(settings, clock()) else null
        content.addView(targetCard(settings, window), ParticipantStyle.cardParams(c))

        content.addView(ParticipantStyle.card(c).apply {
            addView(ParticipantStyle.text(c, "실험 상태", 15f, ParticipantStyle.SUBTEXT))
            val phase = info.experimentPhase()
            addView(ParticipantStyle.text(c, phaseLabel(phase), 20f,
                if (phase != null) ParticipantStyle.TEXT else ParticipantStyle.FAINT, bold = true).apply {
                setPadding(0, ParticipantStyle.dp(c, 6f), 0, 0)
            })
        }, ParticipantStyle.cardParams(c))
    }

    private fun targetCard(settings: BedtimeSettings, window: SleepWindow?): View = ParticipantStyle.card(context).apply {
        val c = context
        val now = clock()
        val inWindow = window?.contains(now) == true
        // 취침 구간이 열려 있으면(목표 30분 전 ~ 기상) 지금 구간의 목표, 아니면 다음 구간의 목표
        addView(ParticipantStyle.text(c, if (inWindow) "이번 목표 취침 시각" else "다음 목표 취침 시각", 15f, ParticipantStyle.SUBTEXT))
        if (window == null) {
            addView(ParticipantStyle.text(c, "설정 전", 40f, ParticipantStyle.FAINT, bold = true))
            addView(ParticipantStyle.link(c, "목표 시간 설정 ›") { navigator.editBedtime() })
            return@apply
        }
        addView(ParticipantStyle.text(c, window.target.format(TIME), 64f, bold = true).apply {
            includeFontPadding = false
            setPadding(0, ParticipantStyle.dp(c, 8f), 0, ParticipantStyle.dp(c, 4f))
        })
        addView(ParticipantStyle.text(c, window.target.format(DATE), 18f, bold = true))
        val wake = if (window.wake.toLocalDate() == window.target.toLocalDate()) window.wake.format(TIME)
        else window.wake.format(DATE_TIME)
        addView(ParticipantStyle.text(c, "기상 $wake", 16f, ParticipantStyle.SUBTEXT).apply {
            setPadding(0, ParticipantStyle.dp(c, 4f), 0, 0)
        })
        val note = if (inWindow) "지금은 취침 준비 시간이에요."
        else "${window.triggerStart.format(TIME)}부터 취침 준비를 확인해요."
        addView(ParticipantStyle.text(c, note, 15f, ParticipantStyle.SUBTEXT).apply {
            setPadding(0, ParticipantStyle.dp(c, 12f), 0, 0)
        })
        if (settings.weekdayBedtimes.isNotEmpty()) {
            addView(ParticipantStyle.text(c, "요일별 시각 ${settings.weekdayBedtimes.size}개 적용 중", 14f, ParticipantStyle.SUBTEXT))
        }
        addView(ParticipantStyle.link(c, "목표 시간 수정 ›") { navigator.editBedtime() })
    }
}

/** 내 프로필: 참여자 ID, 목표 시간 수정, 목표 달성 기록, (디버그 빌드) 개발자 모드. */
class ProfileScreen(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val info: ParticipantInfoSource,
    private val navigator: ParticipantNavigator
) {
    private val content = ParticipantStyle.page(context)
    val root: View = ScrollView(context).apply {
        isFillViewport = true
        addView(content)
    }

    fun render() {
        content.removeAllViews()
        val c = context
        content.addView(ParticipantStyle.text(c, "내 프로필", 26f, bold = true).apply {
            setPadding(0, 0, 0, ParticipantStyle.dp(c, 16f))
        })

        content.addView(ParticipantStyle.card(c).apply {
            addView(ParticipantStyle.labeledRow(c, "참여자 ID", info.participantId(), "등록 정보 없음"))
        }, ParticipantStyle.cardParams(c))

        val s = store.load()
        content.addView(ParticipantStyle.card(c).apply {
            addView(ParticipantStyle.text(c, "목표 시간", 18f, bold = true))
            addView(ParticipantStyle.labeledRow(c, "목표 취침 시각", s.commonBedtime?.let { BedtimeSettings.formatBedtime(it) }, "설정 전"))
            addView(ParticipantStyle.labeledRow(c, "기상 시각", s.wakeTime?.let { BedtimeSettings.format(it) }, "설정 전"))
            addView(ParticipantStyle.labeledRow(c, "요일별 시각",
                if (s.weekdayBedtimes.isEmpty()) null else "${s.weekdayBedtimes.size}개 요일", "없음"))
            addView(View(c), LinearLayout.LayoutParams(1, ParticipantStyle.dp(c, 12f)))
            addView(ParticipantStyle.primaryButton(c, "목표 시간 수정") { navigator.editBedtime() })
        }, ParticipantStyle.cardParams(c))

        content.addView(ParticipantStyle.card(c).apply {
            addView(ParticipantStyle.text(c, "목표 달성 기록", 18f, bold = true))
            val summary = info.achievementSummary()
            addView(ParticipantStyle.text(c, summary ?: "집계 준비 중", 16f,
                if (summary != null) ParticipantStyle.TEXT else ParticipantStyle.FAINT).apply {
                setPadding(0, ParticipantStyle.dp(c, 8f), 0, 0)
            })
        }, ParticipantStyle.cardParams(c))

        if (isDebugBuild(c)) {
            content.addView(ParticipantStyle.card(c).apply {
                addView(ParticipantStyle.link(c, "개발자 모드 ›") {
                    navigator.open(DeveloperModeScreen(c, NotConnectedDebugStatus, navigator).root)
                })
            }, ParticipantStyle.cardParams(c))
        }
    }

    companion object {
        /** 디버그 빌드 여부. 이 프로젝트는 BuildConfig를 만들지 않으므로 debuggable 플래그로 판단한다. */
        fun isDebugBuild(context: Context): Boolean =
            context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    }
}

/** 개발자 모드(디버그 빌드 전용): 실시간 상태(연결된 항목만 수치)와 기존 시험 화면 진입. */
class DeveloperModeScreen(
    private val context: Context,
    private val status: DebugStatusSource,
    private val navigator: ParticipantNavigator
) {
    val root: View = ScrollView(context).apply {
        fitsSystemWindows = true
        setBackgroundColor(ParticipantStyle.BACKGROUND)
        isFillViewport = true
        val c = context
        addView(ParticipantStyle.page(c).apply {
            addView(ParticipantStyle.link(c, "‹ 뒤로") { navigator.back() })
            addView(ParticipantStyle.text(c, "개발자 모드", 26f, bold = true))
            addView(ParticipantStyle.text(c, c.getString(R.string.setup_message), 14f, ParticipantStyle.SUBTEXT).apply {
                setPadding(0, ParticipantStyle.dp(c, 4f), 0, ParticipantStyle.dp(c, 16f))
            })

            addView(ParticipantStyle.card(c).apply {
                addView(ParticipantStyle.text(c, "실시간 상태", 18f, bold = true))
                addView(ParticipantStyle.text(c, "실제 데이터가 연결된 항목만 수치로 표시합니다.", 14f, ParticipantStyle.SUBTEXT))
                val rows = listOf(
                    "앱 상태" to status.appState(),
                    "트리거 조건" to status.triggerConditions(),
                    "최근 10초 조도 중앙값" to status.illuminanceMedian10s(),
                    "자세 각도 차이" to status.postureAngleDiff(),
                    "30초 유지 타이머" to status.holdTimer30s(),
                    "가림 진행률" to status.obscureProgress()
                )
                for ((label, value) in rows) addView(ParticipantStyle.labeledRow(c, label, value, "연결 전"))
            }, ParticipantStyle.cardParams(c))

            addView(ParticipantStyle.card(c).apply {
                addView(ParticipantStyle.text(c, "시험 화면 (가짜 입력)", 18f, bold = true).apply {
                    setPadding(0, 0, 0, ParticipantStyle.dp(c, 12f))
                })
                addView(ParticipantStyle.primaryButton(c, "개입 흐름 시험") { navigator.openInterventionFlowTest() })
                addView(View(c), LinearLayout.LayoutParams(1, ParticipantStyle.dp(c, 10f)))
                addView(ParticipantStyle.primaryButton(c, "자세·효과 시험") { navigator.openPostureEffectTest() })
            }, ParticipantStyle.cardParams(c))
        })
    }
}

/**
 * 참여자 화면 틀: 위쪽 내용 + 하단 '홈'·'내 프로필' 탭.
 * 뒤로 가기: '내 프로필'에서는 '홈'으로, '홈'에서는 처리하지 않는다(앱의 두 번 눌러 종료로 넘김).
 */
class ParticipantShell(
    private val context: Context,
    store: BedtimeSettingsStore,
    info: ParticipantInfoSource,
    navigator: ParticipantNavigator
) {
    private enum class Tab { HOME, PROFILE }

    private val home = HomeScreen(context, store, info, navigator)
    private val profile = ProfileScreen(context, store, info, navigator)
    private val container = android.widget.FrameLayout(context)
    private val homeTab = tabButton("홈") { select(Tab.HOME) }
    private val profileTab = tabButton("내 프로필") { select(Tab.PROFILE) }
    private var current = Tab.HOME

    val root: View = object : LinearLayout(context) {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            select(current) // 수정 화면에서 돌아오면 최신 설정으로 다시 그린다
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(ParticipantStyle.BACKGROUND)
        addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(View(context).apply { setBackgroundColor(ParticipantStyle.DIVIDER) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(ParticipantStyle.CARD)
            addView(homeTab, LinearLayout.LayoutParams(0, ParticipantStyle.dp(context, 60f), 1f))
            addView(profileTab, LinearLayout.LayoutParams(0, ParticipantStyle.dp(context, 60f), 1f))
        })
    }

    /** @return 뒤로 가기를 여기서 처리했으면 true. */
    fun handleBack(): Boolean {
        if (current == Tab.PROFILE) {
            select(Tab.HOME)
            return true
        }
        return false
    }

    private fun select(tab: Tab) {
        current = tab
        container.removeAllViews()
        when (tab) {
            Tab.HOME -> { home.render(); container.addView(home.root) }
            Tab.PROFILE -> { profile.render(); container.addView(profile.root) }
        }
        style(homeTab, tab == Tab.HOME)
        style(profileTab, tab == Tab.PROFILE)
    }

    private fun tabButton(label: String, onClick: () -> Unit) = ParticipantStyle.text(context, label, 16f).apply {
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun style(tab: android.widget.TextView, selected: Boolean) {
        tab.setTextColor(if (selected) ParticipantStyle.PRIMARY else ParticipantStyle.SUBTEXT)
        tab.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }
}
