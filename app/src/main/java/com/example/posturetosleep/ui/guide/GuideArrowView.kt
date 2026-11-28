package com.example.posturetosleep.ui.guide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin

/**
 * 교정 방향 화살표(2D). 참고 이미지처럼 넓고 두꺼운 머리, 꼬리로 갈수록 넓어지며 투명해지는 곡선 몸통, 흰색.
 *
 * 애니메이션: 한 주기([GuideConfig.arrowPeriodMs]) 동안 화살표 방향으로 [GuideConfig.arrowTravelDp]만큼
 * 움직이며, 불투명도는 sin(π·t)로 0에서 나타나 0으로 사라진다. 주기 경계에서 0이라 깜빡이지 않는다.
 * 크기 변화·회전 애니메이션은 없다(취침 유도 앱이라 자극을 줄인다).
 */
class GuideArrowView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    // 11-28 피드백: 어두운 테두리 없이 흰 채움(꼬리 투명 그라데이션)만 그린다.
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private var gradientFor = -1f

    var config = GuideConfig()
        set(value) { field = value; gradientFor = -1f; invalidate() }

    /** 1 이하로 둔다. 다른 앱 위 창이면 창 불투명도로 나눈 값까지 올려 최종 불투명도를 맞춘다. */
    var alphaCompensation = 1f

    private var arrow: ScreenArrow? = null
    /** 곡선이 휘는 쪽(+1/−1). 화살표가 캐릭터 바깥쪽으로 휘게 한다. */
    private var bend = 1f
    /** 화살표를 기준점에서 비켜 놓는 거리(px). 휴대폰·몸을 가리지 않게. */
    private var sideOffsetPx = 0f

    fun show(a: ScreenArrow?, bendSign: Float, sideOffsetDp: Float) {
        arrow = a
        val b = if (bendSign < 0) -1f else 1f
        if (b != bend) gradientFor = -1f
        bend = b
        sideOffsetPx = sideOffsetDp * density
        invalidate()
    }

    /** 자세 변화 애니메이션과 박자를 맞출 때의 반복 시작 시각(uptimeMillis). 음수면 자체 주기. */
    private var cycleOriginMs = -1L
    private var cycleMoveMs = 0L
    private var cycleHoldMs = 0L

    /** 캐릭터가 움직이는 [moveMs] 동안 화살표가 한 번 흐르고, 목표에서 멈추는 [holdMs] 동안은 쉰다. */
    fun syncCycle(originMs: Long, moveMs: Long, holdMs: Long) {
        cycleOriginMs = originMs
        cycleMoveMs = moveMs
        cycleHoldMs = holdMs
        invalidate()
    }

    fun clearCycle() { cycleOriginMs = -1L }

    override fun onDraw(canvas: Canvas) {
        val a = arrow ?: return
        val c = config
        val now = SystemClock.uptimeMillis()
        val t: Float
        if (cycleOriginMs >= 0 && cycleMoveMs > 0) {
            val elapsed = (now - cycleOriginMs).mod(cycleMoveMs + cycleHoldMs)
            if (elapsed >= cycleMoveMs) { postInvalidateOnAnimation(); return } // 목표에서 멈춘 동안은 쉰다
            t = elapsed.toFloat() / cycleMoveMs
        } else {
            t = (now % c.arrowPeriodMs).toFloat() / c.arrowPeriodMs
        }
        val alpha = (c.arrowMaxAlpha * alphaCompensation).coerceIn(0f, 1f) * sin(PI * t).toFloat()
        // 기준점(몸 옆)을 중심으로 이동 거리의 앞뒤 절반씩. 캐릭터와 같은 곡선으로 부드럽게 출발·멈춘다.
        val travel = c.arrowTravelDp * density * (PostureGuideMath.easeInOut(t.toDouble()).toFloat() - 0.5f)
        // 기준점에서 진행 방향의 수직으로 비켜 놓고, 진행 방향으로 움직인다.
        val nx = -a.dirY * bend
        val ny = a.dirX * bend
        val cx = a.x + nx * sideOffsetPx + a.dirX * travel
        val cy = a.y + ny * sideOffsetPx + a.dirY * travel
        val angle = Math.toDegrees(atan2(a.dirY.toDouble(), a.dirX.toDouble())).toFloat() + 90f

        val s = c.arrowScale * density
        val length = 64f * s
        if (gradientFor != length) buildShape(s, length)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angle)
        canvas.translate(0f, length / 2) // 화살표 중심이 기준점에 오게(끝은 진행 방향)
        fill.alpha = (alpha * 255).toInt()
        canvas.drawPath(path, fill)
        canvas.restore()
        postInvalidateOnAnimation()
    }

    /** 위(−y)를 향하는 화살표. 꼬리(y = 0)에서 끝(y = −length)까지. */
    private fun buildShape(s: Float, length: Float) {
        val headLen = 24f * s
        val headHalf = 22f * s
        val neckHalf = 10f * s
        val tailHalf = 17f * s
        val bendX = bend * 12f * s
        val neckY = -(length - headLen)
        path.reset()
        path.moveTo(-tailHalf + bendX, 0f)
        path.quadTo(-neckHalf + bendX * 0.2f, neckY * 0.55f, -neckHalf, neckY)
        path.lineTo(-headHalf, neckY)
        path.lineTo(0f, -length)
        path.lineTo(headHalf, neckY)
        path.lineTo(neckHalf, neckY)
        path.quadTo(neckHalf + bendX * 0.2f, neckY * 0.55f, tailHalf + bendX, 0f)
        path.close()
        fill.shader = LinearGradient(
            0f, 0f, 0f, neckY,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(255, 250, 250, 250), Color.WHITE),
            floatArrayOf(0f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        gradientFor = length
    }
}
