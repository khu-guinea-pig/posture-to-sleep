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
            frostTone = enumOr(prefs.getString(K_TONE, null), d.frostTone)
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
    }
}

/** [개발자 모드 전용] 판단 윈도우 길이 조절값을 기기에 저장하고 [ZoneWindowSetting]에 반영한다. */
object ZoneWindowStore {
    private const val PREFS = "ui_zone_settings"
    private const val KEY = "window_ms"

    fun load(context: Context) {
        val v = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY, -1L)
        ZoneWindowSetting.overrideMs = v.takeIf { it in ZoneWindowSetting.MIN_MS..ZoneWindowSetting.MAX_MS }
    }

    fun save(context: Context, ms: Long) {
        ZoneWindowSetting.overrideMs = ms
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, ms).apply()
    }
}
