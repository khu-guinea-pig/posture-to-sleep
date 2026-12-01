package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.os.Handler
import android.os.Looper
import kotlin.math.ceil

/**
 * 네 모서리 가림(검정·불투명 유리)을 그리는 View. 모양은 [CornerMaskShape], 값은 [MaskSettings].
 *
 * 화면 전체의 강도 지도를 축소 비트맵으로 한 번 만들고([CornerMaskShape.alphaAtScreen]: 네 모서리 중 가장 큰 값),
 * 색을 입혀 확대해 그린다. 모서리 크기가 짧은 변의 절반을 넘어 두 모서리가 겹쳐도 겹친 곳이 더 진해지지 않는다.
 * 설정이나 크기가 바뀔 때만 다시 만든다. 블러·없음 방식이면 아무것도 그리지 않는다(블러는 [BlurCornerWindows]).
 *
 * @param windowAlpha 이 View가 들어간 창의 `LayoutParams.alpha`. 최종 불투명도 = 픽셀 불투명도 × 창 alpha 이므로
 *   픽셀 불투명도를 (원하는 최종 불투명도 ÷ 창 alpha)로 그린다. 창 alpha보다 진하게는 그릴 수 없다.
 */
class CornerMaskView(context: Context, private val windowAlpha: Float = 1f) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { isDither = true }
    private val dst = Rect()
    private var bitmap: Bitmap? = null
    private var bitmapKey: List<Any>? = null
    private var filterRgb: Int? = null
    private val movingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = android.graphics.Matrix()
    private val handler = Handler(Looper.getMainLooper())
    private var motionStart = 0L
    private val frame = object : Runnable { override fun run() { if (isAttachedToWindow && settings?.style == MaskStyle.MOVING_STRIPE) { invalidate(); handler.postDelayed(this, 16L) } } }
    private val circleStep = object : Runnable { override fun run() { if (isAttachedToWindow && isSteppedStyle(settings?.style)) { invalidate(); handler.postDelayed(this, periodMs()) } } }
    private var gradientKey: List<Any>? = null
    private var stripeShader: Shader? = null
    private var circleShader: Shader? = null
    private var rectangleShader: Shader? = null

    /** null이면 그리지 않는다. */
    var settings: MaskSettings? = null
        set(value) {
            val v = value?.sanitized()
            if (v == field) return
            field = v
            motionStart = SystemClock.uptimeMillis()
            handler.removeCallbacks(frame); handler.removeCallbacks(circleStep)
            if (isAttachedToWindow) startMotion()
            invalidate()
        }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); startMotion() }
    override fun onDetachedFromWindow() { handler.removeCallbacks(frame); handler.removeCallbacks(circleStep); super.onDetachedFromWindow() }

    private fun periodMs() = (((settings?.let { when (it.style) { MaskStyle.MOVING_STRIPE -> it.stripePeriodSeconds; MaskStyle.MOVING_CIRCLE -> it.circlePeriodSeconds; MaskStyle.MOVING_RECTANGLE -> it.rectanglePeriodSeconds; else -> 10 } } ?: 10) * 1000L)).coerceAtLeast(1000L)
    private fun isSteppedStyle(style: MaskStyle?) = style == MaskStyle.MOVING_CIRCLE || style == MaskStyle.MOVING_RECTANGLE
    private fun startMotion() { when (settings?.style) { MaskStyle.MOVING_STRIPE -> handler.post(frame); MaskStyle.MOVING_CIRCLE, MaskStyle.MOVING_RECTANGLE -> handler.postDelayed(circleStep, periodMs()); else -> Unit } }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bitmapKey = null
    }

    override fun onDraw(canvas: Canvas) {
        val s = settings ?: return
        if (s.style == MaskStyle.MOVING_STRIPE || s.style == MaskStyle.MOVING_CIRCLE || s.style == MaskStyle.MOVING_RECTANGLE) { drawMoving(canvas, s); return }
        if (s.style != MaskStyle.BLACK && s.style != MaskStyle.FROSTED) return
        val finalAlpha = s.fillAlpha()
        if (finalAlpha <= 0f || width == 0 || height == 0) return
        val bmp = maskBitmap(s)
        val pixelAlpha = (finalAlpha / windowAlpha).coerceIn(0f, 1f)
        if (filterRgb != s.fillRgb()) setTint(s.fillRgb())
        paint.alpha = (pixelAlpha * 255 + 0.5f).toInt()
        dst.set(0, 0, width, height)
        canvas.drawBitmap(bmp, null, dst, paint)
    }

    private fun drawMoving(canvas: Canvas, s: MaskSettings) {
        if (width == 0 || height == 0) return
        val rectangle = s.style == MaskStyle.MOVING_RECTANGLE
        val alpha = ((when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripeAlpha; MaskStyle.MOVING_CIRCLE -> s.circleAlpha; else -> s.rectangleAlpha }) / windowAlpha).coerceIn(0f, 1f)
        val frosted = when (s.style) { MaskStyle.MOVING_STRIPE -> s.stripeFrosted; MaskStyle.MOVING_CIRCLE -> s.circleFrosted; else -> s.rectangleFrosted }
        val rgb = if (frosted) s.frostTone.rgb else Color.BLACK
        movingPaint.color = rgb
        movingPaint.alpha = (alpha * 255f + .5f).toInt()
        val elapsed = (SystemClock.uptimeMillis() - motionStart).coerceAtLeast(0L)
        ensureGradients(s, rgb)
        if (s.style == MaskStyle.MOVING_STRIPE) {
            val w = minOf(width, height) * s.stripeWidthFraction
            val travel = (width - w).coerceAtLeast(0f)
            val phase = (elapsed % periodMs()).toFloat() / periodMs()
            val x = travel * (0.5f - 0.5f * kotlin.math.cos(phase * 2f * Math.PI).toFloat())
            shaderMatrix.setTranslate(x, 0f); stripeShader?.setLocalMatrix(shaderMatrix)
            movingPaint.shader = stripeShader
            canvas.drawRect(x, 0f, x + w, height.toFloat(), movingPaint)
            movingPaint.shader = null
        } else if (!rectangle) {
            val d = minOf(width, height) * s.circleDiameterFraction
            val count = 5
            val phase = (elapsed / periodMs()).toInt() % count
            val positions = arrayOf(.18f to .2f, .82f to .22f, .5f to .5f, .2f to .78f, .8f to .78f)
            val (px, py) = positions[phase]
            val cx = width * px; val cy = height * py; val radius = d / 2f
            shaderMatrix.setTranslate(cx, cy); circleShader?.setLocalMatrix(shaderMatrix)
            movingPaint.shader = circleShader
            canvas.drawCircle(cx, cy, radius, movingPaint)
            movingPaint.shader = null
        } else {
            val w = minOf(width, height) * s.rectangleWidthFraction
            val h = w * 3f / 2f
            val phase = (elapsed / periodMs()).toInt() % RECT_POSITIONS.size
            val (px, py) = RECT_POSITIONS[phase]
            val left = ((width - w) * px).coerceIn(0f, (width - w).coerceAtLeast(0f))
            val top = ((height - h) * py).coerceIn(0f, (height - h).coerceAtLeast(0f))
            shaderMatrix.setTranslate(left, top); rectangleShader?.setLocalMatrix(shaderMatrix)
            movingPaint.shader = rectangleShader
            val rect = android.graphics.RectF(left, top, left + w, top + h)
            val corner = minOf(w, h) * .06f
            canvas.drawRoundRect(rect, corner, corner, movingPaint)
            movingPaint.shader = null
        }
    }

    private fun ensureGradients(s: MaskSettings, rgb: Int) {
        val key = listOf(width, height, rgb, s.stripeGradientFraction, s.circleGradientFraction, s.rectangleGradientFraction)
        if (key == gradientKey) return
        gradientKey = key
        val edge = rgb and 0x00FFFFFF
        val stripeBand = minOf(width, height) * s.stripeWidthFraction * s.stripeGradientFraction
        val stripeW = minOf(width, height) * s.stripeWidthFraction
        val stripeFade = (s.stripeGradientFraction / 2f).coerceIn(0f, .5f)
        stripeShader = if (s.stripeGradientFraction <= 0f) null else android.graphics.LinearGradient(0f, 0f, stripeW, 0f, intArrayOf(edge, rgb or (0xFF shl 24), rgb or (0xFF shl 24), edge), floatArrayOf(0f, stripeFade, 1f - stripeFade, 1f), Shader.TileMode.CLAMP)
        val radius = minOf(width, height) * s.circleDiameterFraction / 2f
        val inner = radius * (1f - s.circleGradientFraction)
        circleShader = if (s.circleGradientFraction <= 0f) null else RadialGradient(0f, 0f, radius, intArrayOf(rgb or (0xFF shl 24), rgb or (0xFF shl 24), edge and 0x00FFFFFF), floatArrayOf(0f, (inner / radius).coerceIn(0f, 1f), 1f), Shader.TileMode.CLAMP)
        val rectW = minOf(width, height) * s.rectangleWidthFraction
        val rectH = rectW * 3f / 2f
        val bandX = rectW * s.rectangleGradientFraction; val bandY = rectH * s.rectangleGradientFraction
        val fade = (s.rectangleGradientFraction / 2f).coerceIn(0f, .5f)
        val vertical = if (s.rectangleGradientFraction <= 0f) null else android.graphics.LinearGradient(0f, 0f, 0f, rectH, intArrayOf(edge, rgb or (0xFF shl 24), rgb or (0xFF shl 24), edge), floatArrayOf(0f, fade, 1f - fade, 1f), Shader.TileMode.CLAMP)
        val horizontal = if (s.rectangleGradientFraction <= 0f) null else android.graphics.LinearGradient(0f, 0f, rectW, 0f, intArrayOf(edge, rgb or (0xFF shl 24), rgb or (0xFF shl 24), edge), floatArrayOf(0f, fade, 1f - fade, 1f), Shader.TileMode.CLAMP)
        rectangleShader = if (horizontal == null || vertical == null) null else android.graphics.ComposeShader(horizontal, vertical, android.graphics.PorterDuff.Mode.MULTIPLY)
    }

    /** 색이 바뀔 때만 필터를 새로 만든다(그리기 중 할당 줄이기). */
    private fun setTint(rgb: Int) {
        filterRgb = rgb
        paint.colorFilter = PorterDuffColorFilter(0xFF000000.toInt() or rgb, PorterDuff.Mode.SRC_IN)
    }

    /** 화면 전체 강도 지도(검정 + 알파). */
    private fun maskBitmap(s: MaskSettings): Bitmap {
        val key = listOf(width, height, s.sizeFraction, s.shapeExponent, s.softness)
        bitmap?.takeIf { key == bitmapKey }?.let { return it }
        val bw = ceil(width / DOWNSCALE).toInt().coerceAtLeast(1)
        val bh = ceil(height / DOWNSCALE).toInt().coerceAtLeast(1)
        val size = CornerMaskShape.cornerSizePx(width, height, s.sizeFraction)
        val pixels = IntArray(bw * bh)
        val sx = width / bw.toFloat()
        val sy = height / bh.toFloat()
        for (j in 0 until bh) {
            val y = (j + 0.5f) * sy
            for (i in 0 until bw) {
                val a = CornerMaskShape.alphaAtScreen((i + 0.5f) * sx, y, width.toFloat(), height.toFloat(),
                    size, s.shapeExponent, s.softness)
                pixels[j * bw + i] = (a * 255f + 0.5f).toInt() shl 24
            }
        }
        val bmp = Bitmap.createBitmap(pixels, bw, bh, Bitmap.Config.ARGB_8888)
        bitmap = bmp
        bitmapKey = key
        return bmp
    }

    private companion object {
        val RECT_POSITIONS = arrayOf(.05f to .05f, .5f to .05f, .95f to .05f, .95f to .5f, .95f to .95f, .5f to .95f, .05f to .95f, .05f to .5f)
        /** 강도 지도 축소 배율. 값이 부드럽게 변하므로 확대해도 계단이 보이지 않는다. */
        const val DOWNSCALE = 3f
    }
}
