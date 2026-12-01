package com.example.posturetosleep.ui.intervention

import android.content.Context

/**
 * 모서리 가림 설정을 기기에 저장한다(B 전용 저장소 `ui_mask_settings`). 서버로 보내지 않는다.
 * 11-30 사용자 결정: 개발자 모드에서 고른 방식·값을 실제 개입도 쓴다. 저장값이 없으면 [MaskSettings.REAL_INTERVENTION].
 */
class MaskSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): MaskSettings {
        val d = MaskSettings()
        return MaskSettings(
            style = enumOr(prefs.getString(K_STYLE, null), d.style),
            sizeFraction = prefs.getFloat(K_SIZE, d.sizeFraction),
            shapeExponent = prefs.getFloat(K_SHAPE, d.shapeExponent),
            softness = prefs.getFloat(K_SOFT, d.softness),
            blackAlpha = prefs.getFloat(K_BLACK, d.blackAlpha),
            blurRadiusPx = prefs.getInt(K_BLUR, d.blurRadiusPx),
            blurSteps = prefs.getInt(K_STEPS, d.blurSteps),
            frostedAlpha = prefs.getFloat(K_FROST, d.frostedAlpha),
            frostTone = enumOr(prefs.getString(K_TONE, null), d.frostTone),
            stripeWidthFraction = prefs.getFloat(K_STRIPE, d.stripeWidthFraction),
            circleDiameterFraction = prefs.getFloat(K_CIRCLE, d.circleDiameterFraction),
            movingAlpha = prefs.getFloat(K_MOVING_ALPHA, d.movingAlpha),
            movementPeriodSeconds = prefs.getInt(K_PERIOD, d.movementPeriodSeconds),
            movingFrosted = prefs.getBoolean(K_MOVING_FROST, d.movingFrosted),
            rectangleWidthFraction = prefs.getFloat(K_RECT_WIDTH, d.rectangleWidthFraction),
            stripeGradientFraction = prefs.getFloat(K_STRIPE_GRADIENT, d.stripeGradientFraction),
            circleGradientFraction = prefs.getFloat(K_CIRCLE_GRADIENT, d.circleGradientFraction),
            rectangleGradientFraction = prefs.getFloat(K_RECT_GRADIENT, d.rectangleGradientFraction),
            rectangleAlpha = prefs.getFloat(K_RECT_ALPHA, d.rectangleAlpha),
            rectanglePeriodSeconds = prefs.getInt(K_RECT_PERIOD, d.rectanglePeriodSeconds),
            rectangleFrosted = prefs.getBoolean(K_RECT_FROST, d.rectangleFrosted),
            stripeAlpha = prefs.getFloat(K_STRIPE_ALPHA, d.stripeAlpha), circleAlpha = prefs.getFloat(K_CIRCLE_ALPHA, d.circleAlpha),
            stripePeriodSeconds = prefs.getInt(K_STRIPE_PERIOD, d.stripePeriodSeconds), circlePeriodSeconds = prefs.getInt(K_CIRCLE_PERIOD, d.circlePeriodSeconds),
            stripeFrosted = prefs.getBoolean(K_STRIPE_FROST, d.stripeFrosted), circleFrosted = prefs.getBoolean(K_CIRCLE_FROST, d.circleFrosted)
        ).sanitized()
    }

    fun save(s: MaskSettings) {
        prefs.edit()
            .putString(K_STYLE, s.style.name)
            .putFloat(K_SIZE, s.sizeFraction)
            .putFloat(K_SHAPE, s.shapeExponent)
            .putFloat(K_SOFT, s.softness)
            .putFloat(K_BLACK, s.blackAlpha)
            .putInt(K_BLUR, s.blurRadiusPx)
            .putInt(K_STEPS, s.blurSteps)
            .putFloat(K_FROST, s.frostedAlpha)
            .putString(K_TONE, s.frostTone.name)
            .putFloat(K_STRIPE, s.stripeWidthFraction).putFloat(K_CIRCLE, s.circleDiameterFraction)
            .putFloat(K_MOVING_ALPHA, s.movingAlpha).putInt(K_PERIOD, s.movementPeriodSeconds)
            .putBoolean(K_MOVING_FROST, s.movingFrosted)
            .putFloat(K_RECT_WIDTH, s.rectangleWidthFraction)
            .putFloat(K_STRIPE_GRADIENT, s.stripeGradientFraction).putFloat(K_CIRCLE_GRADIENT, s.circleGradientFraction)
            .putFloat(K_RECT_GRADIENT, s.rectangleGradientFraction).putFloat(K_RECT_ALPHA, s.rectangleAlpha)
            .putInt(K_RECT_PERIOD, s.rectanglePeriodSeconds).putBoolean(K_RECT_FROST, s.rectangleFrosted)
            .putFloat(K_STRIPE_ALPHA, s.stripeAlpha).putFloat(K_CIRCLE_ALPHA, s.circleAlpha)
            .putInt(K_STRIPE_PERIOD, s.stripePeriodSeconds).putInt(K_CIRCLE_PERIOD, s.circlePeriodSeconds)
            .putBoolean(K_STRIPE_FROST, s.stripeFrosted).putBoolean(K_CIRCLE_FROST, s.circleFrosted)
            .apply()
    }

    fun reset(): MaskSettings {
        prefs.edit().clear().apply()
        return MaskSettings()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback

    private companion object {
        const val PREFS = "ui_mask_settings"
        const val K_STYLE = "style"
        const val K_SIZE = "size"
        const val K_SHAPE = "shape"
        const val K_SOFT = "softness"
        const val K_BLACK = "black_alpha"
        const val K_BLUR = "blur_radius"
        const val K_STEPS = "blur_steps"
        const val K_FROST = "frost_alpha"
        const val K_TONE = "frost_tone"
        const val K_STRIPE = "stripe_width"
        const val K_CIRCLE = "circle_diameter"
        const val K_MOVING_ALPHA = "moving_alpha"
        const val K_PERIOD = "movement_period"
        const val K_MOVING_FROST = "moving_frosted"
        const val K_RECT_WIDTH = "rect_width"
        const val K_STRIPE_GRADIENT = "stripe_gradient"
        const val K_CIRCLE_GRADIENT = "circle_gradient"
        const val K_RECT_GRADIENT = "rect_gradient"
        const val K_RECT_ALPHA = "rect_alpha"
        const val K_RECT_PERIOD = "rect_period"
        const val K_RECT_FROST = "rect_frosted"
        const val K_STRIPE_ALPHA = "stripe_alpha"
        const val K_CIRCLE_ALPHA = "circle_alpha"
        const val K_STRIPE_PERIOD = "stripe_period"
        const val K_CIRCLE_PERIOD = "circle_period"
        const val K_STRIPE_FROST = "stripe_frosted"
        const val K_CIRCLE_FROST = "circle_frosted"
    }
}

/**
 * [개발자 모드 전용] 판단 윈도우 길이·기준 각도·히스테리시스 조절값을 기기에 저장하고
 * [ZoneWindowSetting]·[ZoneThresholdSetting]에 반영한다(디버그 빌드에서만 불러온다).
 */
object ZoneWindowStore {
    private const val PREFS = "ui_zone_settings"
    private const val KEY = "window_ms"
    private const val KEY_OUTSIDE = "outside_degrees"
    private const val KEY_HYSTERESIS = "hysteresis"

    fun load(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val v = prefs.getLong(KEY, -1L)
        ZoneWindowSetting.overrideMs = v.takeIf { it in ZoneWindowSetting.MIN_MS..ZoneWindowSetting.MAX_MS }
        val out = prefs.getFloat(KEY_OUTSIDE, -1f).toDouble()
        ZoneThresholdSetting.outsideDegrees = out.takeIf { it in ZoneThresholdSetting.CHOICES }
        ZoneThresholdSetting.hysteresis = prefs.getBoolean(KEY_HYSTERESIS, true)
    }

    /** 기준 각도(null = 기본 20°)와 히스테리시스 켬/끔을 저장한다. */
    fun saveThresholds(context: Context, outsideDegrees: Double?, hysteresis: Boolean) {
        ZoneThresholdSetting.outsideDegrees = outsideDegrees
        ZoneThresholdSetting.hysteresis = hysteresis
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (outsideDegrees == null) remove(KEY_OUTSIDE) else putFloat(KEY_OUTSIDE, outsideDegrees.toFloat()) }
            .putBoolean(KEY_HYSTERESIS, hysteresis)
            .apply()
    }

    fun save(context: Context, ms: Long) {
        ZoneWindowSetting.overrideMs = ms
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, ms).apply()
    }
}
