package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.view.View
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

    /** null이면 그리지 않는다. */
    var settings: MaskSettings? = null
        set(value) {
            val v = value?.sanitized()
            if (v == field) return
            field = v
            invalidate()
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bitmapKey = null
    }

    override fun onDraw(canvas: Canvas) {
        val s = settings ?: return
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
        /** 강도 지도 축소 배율. 값이 부드럽게 변하므로 확대해도 계단이 보이지 않는다. */
        const val DOWNSCALE = 3f
    }
}
