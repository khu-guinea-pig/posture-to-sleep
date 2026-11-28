package com.example.posturetosleep.ui.guide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.hypot

/**
 * 목표 방향선([RollDial]) 그리기. 침대를 기준으로 "목표까지 어느 방향으로 얼마나 돌면 되는지"를 보여 준다.
 * - 목표 가슴 방향: 흰 실선 + 끝의 점
 * - 지금 가슴 방향: 흐린 점선
 * - 둘 사이: 흐린 호(남은 각도)
 * 움직이지 않는다(화살표와 캐릭터가 움직이므로 기준선은 고정해 둔다).
 */
class GuideDialView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val target = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val current = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
        pathEffect = DashPathEffect(floatArrayOf(7f * density, 6f * density), 0f)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val arcPath = Path()
    private var dial: RollDial? = null

    /** 다른 앱 위 창이면 창 불투명도로 나눈 값까지 올려 최종 불투명도를 맞춘다. */
    var alphaCompensation = 1f

    fun show(d: RollDial?) {
        dial = d
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val d = dial ?: return
        val k = alphaCompensation
        val (cx, cy) = d.center
        if (d.arc.size >= 2) {
            arcPath.reset()
            arcPath.moveTo(d.arc[0].first, d.arc[0].second)
            for (p in d.arc.drop(1)) arcPath.lineTo(p.first, p.second)
            arc.alpha = (0.7f * k * 255).toInt().coerceAtMost(255)
            canvas.drawPath(arcPath, arc)
            drawArrowHead(canvas, d.arc, (0.9f * k * 255).toInt().coerceAtMost(255))
        }
        d.currentEnd?.let { (x, y) ->
            current.alpha = (0.6f * k * 255).toInt().coerceAtMost(255)
            canvas.drawLine(cx, cy, x, y, current)
        }
        val (tx, ty) = d.targetEnd
        target.alpha = (0.95f * k * 255).toInt().coerceAtMost(255)
        dot.alpha = target.alpha
        canvas.drawLine(cx, cy, tx, ty, target)
        canvas.drawCircle(tx, ty, 5.5f * density, dot)
    }

    /**
     * 호 끝(목표 쪽)에 화살촉: 호 자체가 "이쪽으로 이만큼 돌기" 화살표가 된다(11-28 피드백으로 떠 있는 화살표 대신).
     * 남은 각도가 아주 작아 호가 짧으면 그리지 않는다.
     */
    private fun drawArrowHead(canvas: Canvas, pts: List<Pair<Float, Float>>, alpha: Int) {
        val (ex, ey) = pts.last()
        // 끝에서 조금 떨어진 점으로 방향을 잡는다(마지막 구간이 너무 짧으면 흔들림)
        var i = pts.size - 2
        while (i > 0 && hypot(ex - pts[i].first, ey - pts[i].second) < 6f * density) i--
        val (px, py) = pts[i]
        val dx = ex - px
        val dy = ey - py
        val len = hypot(dx, dy)
        if (len < 4f * density) return
        val ux = dx / len
        val uy = dy / len
        val size = 11f * density
        head.reset()
        head.moveTo(ex + ux * size * 0.35f, ey + uy * size * 0.35f)
        head.lineTo(ex - ux * size + -uy * size * 0.6f, ey - uy * size + ux * size * 0.6f)
        head.lineTo(ex - ux * size - -uy * size * 0.6f, ey - uy * size - ux * size * 0.6f)
        head.close()
        dot.alpha = alpha
        canvas.drawPath(head, dot)
    }

    private val head = Path()
}
