package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.sync.MeasurementCompletion
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.nav.AppRoute
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * 실험 일정(일요일까지 측정 + 월요일부터 개입 3일). 측정 시작 시각이 있으면 그 날짜, 없으면 오늘을 첫날로 본다.
 * 개입 첫날은 시작일 다음 첫 월요일로, 측정 종료 규칙([MeasurementCompletion.endOf])과 같다. 순수 로직.
 */
data class ExperimentSchedule(val start: LocalDate, val fromStartDate: Boolean) {
    val interventionStart: LocalDate get() = start.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    val measureEnd: LocalDate get() = interventionStart.minusDays(1)
    val interventionEnd: LocalDate get() = interventionStart.plusDays(INTERVENTION_DAYS - 1L)

    /** 측정 일수. 시작 요일에 따라 다르다(화요일 시작이면 5일). */
    val measureDays: Int get() = ChronoUnit.DAYS.between(start, interventionStart).toInt()

    /** 첫날부터 마지막 날까지의 날짜. */
    val days: List<LocalDate> get() = (0 until measureDays + INTERVENTION_DAYS).map { start.plusDays(it.toLong()) }

    fun isMeasuring(day: LocalDate): Boolean = !day.isBefore(start) && !day.isAfter(measureEnd)

    companion object {
        const val INTERVENTION_DAYS = 3

        /** [measurementStartedAt]은 UTC ISO 문자열(`LocalSettings.measurementStartedAt`). 없거나 읽을 수 없으면 [today]. */
        fun from(measurementStartedAt: String?, zone: ZoneId, today: LocalDate): ExperimentSchedule {
            val started = measurementStartedAt?.let { runCatching { UtcTime.parse(it).atZone(zone).toLocalDate() }.getOrNull() }
            return if (started != null) ExperimentSchedule(started, true) else ExperimentSchedule(today, false)
        }
    }
}

/**
 * 실험 안내(Notion "온보딩 순서"). 4쪽: 목적 → 과정 → 일정 → 수집 데이터.
 * 쪽마다 경로([com.example.posturetosleep.ui.nav.AppRoute.OnboardingGuide]·`SettingsGuide`)로 열어 뒤로 가기·회전을
 * 기존 경로 규칙에 맡긴다. 이 화면은 한 쪽만 그린다.
 * @param onBack null이면 뒤로 버튼을 숨긴다(온보딩 첫 쪽).
 * @param onNext 아래 버튼. 마지막 쪽이면 [lastButtonLabel]로 표시한다.
 */
class ExperimentGuideScreen(
    context: Context,
    private val page: Int,
    private val schedule: ExperimentSchedule,
    private val today: LocalDate,
    onBack: (() -> Unit)?,
    lastButtonLabel: String,
    onNext: () -> Unit
) {
    val root: View

    init {
        val c = context
        val content = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack, step = page to PAGES))
            when (page) {
                1 -> purpose(c)
                2 -> process(c)
                3 -> schedule(c)
                else -> data(c)
            }
            addView(View(c), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(DesignKit.primaryButton(c, if (page >= PAGES) lastButtonLabel else "다음") { onNext() },
                DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, content)
    }

    private fun LinearLayout.purpose(c: Context) {
        addView(DesignKit.screenTitle(c, "실험 목적", "왜 이 실험을 하는지 알려 드릴게요."))
        addView(DesignKit.card(c, DesignKit.CardStyle.NIGHT).apply {
            addView(DesignKit.text(c, "“이것만 보고 자야지”", DesignTokens.Type.HEADLINE, Palette.ON_NIGHT, bold = true))
            addView(DesignKit.text(c,
                "잠자리에 누운 뒤에도 영상, SNS, 커뮤니티를 계속 보다가 계획한 시각에 잠들지 못할 때가 있어요. " +
                    "자야 하는 걸 알면서도 다음 콘텐츠를 확인하게 되죠.",
                DesignTokens.Type.LABEL, Palette.ON_NIGHT_SUB).apply { setPadding(0, DesignTokens.dp(c, 10f), 0, 0) })
        }, DesignKit.cardParams(c))
        addView(DesignKit.card(c).apply {
            addView(DesignKit.text(c, "이 실험의 목표", DesignTokens.Type.CAPTION, Palette.SUBTEXT, bold = true))
            addView(DesignKit.text(c, "잠들기 전 스마트폰 사용을 멈추고 잠을 청하도록 돕는 것",
                DesignTokens.Type.BODY, Palette.PRIMARY, bold = true).apply { setPadding(0, DesignTokens.dp(c, 6f), 0, 0) })
        }, DesignKit.cardParams(c))
    }

    private fun LinearLayout.process(c: Context) {
        addView(DesignKit.screenTitle(c, "실험 과정", "세 단계로 진행돼요."))
        addView(DesignKit.card(c).apply {
            addView(stepRow(c, 1, MEASURE_COLOR, "측정", "${schedule.measureDays}일",
                "방해 없이 자세만 측정해요", last = false))
            addView(stepRow(c, 2, Palette.FAINT, "분석", null,
                "잠들기 직전 자세를 찾아요", last = false))
            addView(stepRow(c, 3, INTERVENTION_COLOR, "개입", "${ExperimentSchedule.INTERVENTION_DAYS}일",
                "어둡고 누우면 알림이 와요", last = true,
                extra = flowChips(c, listOf("알림", "자세 안내", "흑백·화면 가림"))))
        }, DesignKit.cardParams(c))
        addView(DesignKit.infoNote(c, "매일 목표 취침 30분 전 ~ 기상 시각에만 진행돼요. 사용을 막지는 않아요."))
    }

    /** 단계 한 줄: 왼쪽 번호 원과 다음 단계로 잇는 선, 오른쪽 제목·기간·한 줄 설명. */
    private fun stepRow(
        c: Context, number: Int, color: Int, title: String, days: String?, body: String, last: Boolean, extra: View? = null
    ) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(DesignKit.text(c, number.toString(), DesignTokens.Type.LABEL, Palette.ON_PRIMARY, bold = true).apply {
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                }
            }, LinearLayout.LayoutParams(DesignTokens.dp(c, 32f), DesignTokens.dp(c, 32f)))
            if (!last) addView(View(c).apply { setBackgroundColor(Palette.DIVIDER) },
                LinearLayout.LayoutParams(DesignTokens.dp(c, 2f), 0, 1f).apply {
                    topMargin = DesignTokens.dp(c, 4f)
                    bottomMargin = DesignTokens.dp(c, 4f)
                })
        }, LinearLayout.LayoutParams(DesignTokens.dp(c, 32f), LinearLayout.LayoutParams.MATCH_PARENT).apply {
            marginEnd = DesignTokens.dp(c, 14f)
        })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, DesignTokens.dp(c, 4f), 0, if (last) 0 else DesignTokens.dp(c, 22f))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(DesignKit.text(c, title, DesignTokens.Type.BODY, bold = true))
                days?.let {
                    addView(DesignKit.text(c, it, DesignTokens.Type.CAPTION, color, bold = true).apply {
                        val h = DesignTokens.dp(c, 8f)
                        setPadding(h, DesignTokens.dp(c, 2f), h, DesignTokens.dp(c, 2f))
                        background = DesignKit.roundRect(c, soft(color), 8f)
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = DesignTokens.dp(c, 8f)
                    })
                }
            })
            addView(DesignKit.text(c, body, DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
                setPadding(0, DesignTokens.dp(c, 4f), 0, 0)
            })
            extra?.let { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = DesignTokens.dp(c, 10f) }) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    /** 개입 안의 흐름: 칩 → 칩 → 칩. */
    private fun flowChips(c: Context, steps: List<String>) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        steps.forEachIndexed { i, label ->
            if (i > 0) addView(DesignKit.text(c, "›", DesignTokens.Type.BODY, Palette.FAINT).apply {
                val h = DesignTokens.dp(c, 5f)
                setPadding(h, 0, h, 0)
            })
            addView(DesignKit.text(c, label, 12f, Palette.TEXT).apply {
                val h = DesignTokens.dp(c, 9f)
                setPadding(h, DesignTokens.dp(c, 5f), h, DesignTokens.dp(c, 5f))
                background = DesignKit.roundRect(c, Palette.BACKGROUND, 8f)
            })
        }
    }

    private fun LinearLayout.schedule(c: Context) {
        addView(DesignKit.screenTitle(c, "실험 일정",
            "측정 ${schedule.measureDays}일 + 개입 ${ExperimentSchedule.INTERVENTION_DAYS}일"))
        addView(ExperimentScheduleCard.create(c, schedule, today), DesignKit.cardParams(c))
        addView(DesignKit.infoNote(c,
            if (schedule.fromStartDate) "측정 시작일을 기준으로 보여 드려요."
            else "아직 측정 전이라 오늘 시작한다고 보고 보여 드려요."))
    }

    private fun LinearLayout.data(c: Context) {
        addView(DesignKit.screenTitle(c, "수집하는 데이터", "기기에 기록한 뒤 연구 서버로 보내요."))
        addView(DesignKit.card(c).apply {
            addView(featureRow(c, LineIconView.Icon.MOTION, "기기 자세 (중력 벡터)·주변 밝기",
                "휴대폰이 어느 방향으로 기울어 있는지와 주변 밝기를 1초마다 기록해요. 침대에 누워 있는지 앱이 판단한 결과도 함께 남겨요."))
            addView(DesignKit.divider(c))
            addView(featureRow(c, LineIconView.Icon.BELL, "화면·개입 기록",
                "화면 켜짐·꺼짐, 개입 알림과 시작·일시정지·취소 같은 기록을 남겨요."))
            addView(DesignKit.divider(c))
            addView(featureRow(c, LineIconView.Icon.CALENDAR, "참여 정보",
                "참여자 ID, 목표 취침·기상 시각, 고른 목표 자세를 등록해요."))
        }, DesignKit.cardParams(c))
        addView(DesignKit.infoNote(c, "집 위치와 실제 GPS 위치는 기기에만 두고 서버로 보내지 않아요."))
    }

    private fun featureRow(c: Context, icon: LineIconView.Icon, title: String, body: String) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        val v = DesignTokens.dp(c, 12f)
        setPadding(0, v, 0, v)
        addView(LineIconView(c, icon), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = DesignTokens.dp(c, 14f) })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(DesignKit.text(c, title, DesignTokens.Type.BODY, bold = true))
            addView(DesignKit.text(c, body, DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
                setPadding(0, DesignTokens.dp(c, 4f), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    companion object {
        const val PAGES = AppRoute.GUIDE_PAGES
        private val MEASURE_COLOR = ExperimentScheduleCard.MEASURE_COLOR
        private val INTERVENTION_COLOR = ExperimentScheduleCard.INTERVENTION_COLOR
        private fun soft(color: Int) = ExperimentScheduleCard.soft(color)
    }
}

/**
 * 실험 일정 카드(열흘 날짜 칸 + 측정·개입 기간). 실험 안내 3쪽과 홈에서 같이 쓴다.
 * [title]이 있으면 카드 맨 위에 제목을 붙인다(홈).
 */
object ExperimentScheduleCard {
    val MEASURE_COLOR = Palette.PRIMARY
    val INTERVENTION_COLOR = Color.rgb(112, 96, 230)
    private val DATE = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)
    private val WEEKDAY = DateTimeFormatter.ofPattern("E", Locale.KOREAN)

    fun create(c: Context, schedule: ExperimentSchedule, today: LocalDate, title: String? = null) = DesignKit.card(c).apply {
        title?.let {
            addView(DesignKit.text(c, it, DesignTokens.Type.BODY, bold = true).apply {
                setPadding(0, 0, 0, DesignTokens.dp(c, 12f))
            })
        }
        addView(dayStrip(c, schedule, today))
        addView(DesignKit.divider(c), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            DesignTokens.dp(c, 1f)).apply { topMargin = DesignTokens.dp(c, 16f) })
        addView(rangeRow(c, "측정", MEASURE_COLOR, schedule.start, schedule.measureEnd, schedule.measureDays))
        addView(rangeRow(c, "개입", INTERVENTION_COLOR, schedule.interventionStart, schedule.interventionEnd,
            ExperimentSchedule.INTERVENTION_DAYS))
    }

    fun soft(color: Int) = Color.argb(36, Color.red(color), Color.green(color), Color.blue(color))

    /** 실험 기간을 한 줄 칸으로. 측정은 파랑, 개입은 보라, 오늘은 칸을 채운다. */
    private fun dayStrip(c: Context, schedule: ExperimentSchedule, today: LocalDate) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        for (day in schedule.days) {
            val color = if (schedule.isMeasuring(day)) MEASURE_COLOR else INTERVENTION_COLOR
            val isToday = day == today
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(DesignKit.text(c, day.format(WEEKDAY), 11f, Palette.SUBTEXT).apply { gravity = Gravity.CENTER })
                addView(DesignKit.text(c, day.dayOfMonth.toString(), DesignTokens.Type.CAPTION,
                    if (isToday) Palette.ON_PRIMARY else color, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = DesignKit.roundRect(c, if (isToday) color else soft(color), 8f)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 32f)).apply {
                    topMargin = DesignTokens.dp(c, 4f)
                })
                if (isToday) addView(DesignKit.text(c, "오늘", 10f, color, bold = true).apply { gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                val m = DesignTokens.dp(c, 1.5f)
                setMargins(m, 0, m, 0)
            })
        }
    }

    private fun rangeRow(c: Context, label: String, color: Int, from: LocalDate, to: LocalDate, days: Int) =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, DesignTokens.dp(c, 12f), 0, 0)
            addView(View(c).apply { background = DesignKit.roundRect(c, color, 3f) },
                LinearLayout.LayoutParams(DesignTokens.dp(c, 10f), DesignTokens.dp(c, 10f)).apply {
                    marginEnd = DesignTokens.dp(c, 10f)
                })
            addView(DesignKit.text(c, "$label ${days}일", DesignTokens.Type.LABEL, bold = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(DesignKit.text(c, "${from.format(DATE)} ~ ${to.format(DATE)}", DesignTokens.Type.CAPTION, Palette.SUBTEXT))
        }
}
