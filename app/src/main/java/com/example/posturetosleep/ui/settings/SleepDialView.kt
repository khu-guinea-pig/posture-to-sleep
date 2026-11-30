package com.example.posturetosleep.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import java.time.Duration
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 수면 일정 원형 다이얼(레퍼런스 4번). **보기 전용**: 24시간 시계(위 12AM, 오른쪽 6AM, 아래 12PM, 왼쪽 6PM)에
 * 취침 → 기상 구간을 칠하고 가운데에 수면 시간을 쓴다. 값 입력은 기존 시각 휠([TimeWheelField])로 한다.
 * 자정을 넘는 구간도 하나로 그린다(US-01).
 */
class SleepDialView(context: Context) : View(context) {
    private var bedtime: LocalTime? = null
    private var wake: LocalTime? = null

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val oval = RectF()

    fun show(bedtime: LocalTime?, wake: LocalTime?) {
        this.bedtime = bedtime
        this.wake = wake
        contentDescription = durationOf(bedtime, wake)?.let { "수면 시간 ${formatDuration(it)}" } ?: "수면 시간 미정"
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val size = min(w, DesignTokens.dp(context, 260f))
        setMeasuredDimension(w, size)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val stroke = DesignTokens.dpF(context, 16f)
        val radius = min(width, height) / 2f - stroke
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)

        track.strokeWidth = stroke
        track.color = Palette.TRACK
        canvas.drawCircle(cx, cy, radius, track)

        // 시각 눈금과 4개 표시
        tick.color = Palette.FAINT
        for (h in 0 until 24) {
            val a = angleOf(h * 60)
            val inner = radius - stroke * (if (h % 6 == 0) 1.6f else 1.2f)
            val outer = radius - stroke * 0.9f
            tick.strokeWidth = DesignTokens.dpF(context, if (h % 6 == 0) 1.6f else 1f)
            canvas.drawLine(cx + inner * sin(a), cy - inner * cos(a), cx + outer * sin(a), cy - outer * cos(a), tick)
        }
        text.typeface = Typeface.DEFAULT
        text.color = Palette.SUBTEXT
        text.textSize = DesignTokens.dpF(context, 11f)
        val labelR = radius - stroke * 2.6f
        for ((h, label) in listOf(0 to "12AM", 6 to "6AM", 12 to "12PM", 18 to "6PM")) {
            val a = angleOf(h * 60)
            canvas.drawText(label, cx + labelR * sin(a), cy - labelR * cos(a) + text.textSize * 0.35f, text)
        }

        val b = bedtime
        val w = wake
        val minutes = durationOf(b, w)
        if (b != null && w != null && minutes != null) {
            val start = Math.toDegrees(angleOf(b.hour * 60 + b.minute).toDouble()).toFloat() - 90f
            val sweep = minutes.toMinutes() / (24f * 60f) * 360f
            arc.strokeWidth = stroke
            arc.shader = SweepGradient(cx, cy, intArrayOf(Palette.ACCENT, Palette.PRIMARY, Palette.ACCENT), null)
            canvas.drawArc(oval, start, sweep, false, arc)
            drawKnob(canvas, cx, cy, radius, b, stroke)
            drawKnob(canvas, cx, cy, radius, w, stroke)
        }

        // 가운데 글자
        text.color = Palette.SUBTEXT
        text.textSize = DesignTokens.dpF(context, 13f)
        canvas.drawText("수면 시간", cx, cy - DesignTokens.dpF(context, 10f), text)
        text.typeface = Typeface.DEFAULT_BOLD
        text.color = Palette.TEXT
        text.textSize = DesignTokens.dpF(context, 22f)
        canvas.drawText(minutes?.let { formatDuration(it) } ?: "--", cx, cy + DesignTokens.dpF(context, 18f), text)
    }

    private fun drawKnob(canvas: Canvas, cx: Float, cy: Float, r: Float, t: LocalTime, stroke: Float) {
        val a = angleOf(t.hour * 60 + t.minute)
        val x = cx + r * sin(a)
        val y = cy - r * cos(a)
        knob.color = Palette.SURFACE
        canvas.drawCircle(x, y, stroke * 0.75f, knob)
        knobRing.color = Palette.PRIMARY
        knobRing.strokeWidth = DesignTokens.dpF(context, 2f)
        canvas.drawCircle(x, y, stroke * 0.75f, knobRing)
    }

    /** 자정(위)에서 시계 방향 각도(라디안). */
    private fun angleOf(minuteOfDay: Int): Float = (minuteOfDay / (24f * 60f) * 2 * Math.PI).toFloat()

    companion object {
        /** 취침 → 기상 길이(자정을 넘으면 다음 날 기상). 둘 중 하나라도 없거나 같으면 null. */
        fun durationOf(bedtime: LocalTime?, wake: LocalTime?): Duration? {
            if (bedtime == null || wake == null || bedtime == wake) return null
            var d = Duration.between(bedtime, wake)
            if (d.isNegative) d = d.plusDays(1)
            return d
        }

        fun formatDuration(d: Duration): String {
            val h = d.toHours()
            val m = d.toMinutes() % 60
            return if (m == 0L) "${h}시간" else "${h}시간 ${m}분"
        }
    }
}
