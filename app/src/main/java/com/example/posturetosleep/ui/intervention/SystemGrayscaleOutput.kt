package com.example.posturetosleep.ui.intervention

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * [GrayscaleOutput] 구현: 휴대폰 기본 흑백(접근성 → 색 보정 → 흑백). 켜짐/꺼짐만 된다.
 *
 * 필요 권한: `android.permission.WRITE_SECURE_SETTINGS`. 일반 앱은 받을 수 없고 PC에서 한 번 준다.
 *   adb shell pm grant <패키지> android.permission.WRITE_SECURE_SETTINGS
 * Manifest에 선언되어 있다(B, 팀 공유 사항). 부여가 없으면 [isAvailable] = false이고 아무것도 바꾸지 않는다.
 *
 * 시스템 설정이라 앱이 죽어도 남는다. 처음 켤 때 사용자의 원래 색 보정 값을 저장해 두고,
 * [restore](세션 종료·앱 시작)에서 되돌린다.
 */
class SystemGrayscaleOutput(context: Context) : GrayscaleOutput {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override val supportsGradual: Boolean = false

    /** 마지막으로 적용한 상태(true = 흑백). 아직 쓰지 않았으면 null. */
    var applied: Boolean? = null
        private set
    var lastError: String? = null
        private set

    override fun isAvailable(): Boolean =
        app.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    override fun apply(request: GrayscaleRequest) {
        val on = request.targetSaturation(supportsGradual) < 0.5
        if (applied == on) return
        if (!isAvailable()) {
            lastError = "권한 없음(WRITE_SECURE_SETTINGS)"
            return
        }
        if (on) turnOn() else restore()
    }

    private fun turnOn() {
        val cr = app.contentResolver
        try {
            if (!prefs.getBoolean(KEY_SAVED, false)) {
                prefs.edit()
                    .putBoolean(KEY_SAVED, true)
                    .putInt(KEY_PREV_ENABLED, Settings.Secure.getInt(cr, SETTING_ENABLED, 0))
                    .putInt(KEY_PREV_MODE, Settings.Secure.getInt(cr, SETTING_MODE, -1))
                    .apply()
            }
            Settings.Secure.putInt(cr, SETTING_MODE, MODE_MONOCHROME)
            Settings.Secure.putInt(cr, SETTING_ENABLED, 1)
            applied = true
            lastError = null
            Log.i(TAG, "grayscale on")
        } catch (e: SecurityException) {
            lastError = "쓰기 실패: ${e.javaClass.simpleName}"
            Log.w(TAG, "write failed", e)
        }
    }

    /** 저장해 둔 원래 값으로 되돌린다. 저장한 값이 없으면(우리가 켠 적이 없으면) 아무것도 하지 않는다. */
    override fun restore() {
        if (!prefs.getBoolean(KEY_SAVED, false)) {
            applied = false
            return
        }
        if (!isAvailable()) return
        val cr = app.contentResolver
        try {
            val mode = prefs.getInt(KEY_PREV_MODE, -1)
            if (mode >= 0) Settings.Secure.putInt(cr, SETTING_MODE, mode)
            Settings.Secure.putInt(cr, SETTING_ENABLED, prefs.getInt(KEY_PREV_ENABLED, 0))
            prefs.edit().clear().apply()
            applied = false
            lastError = null
            Log.i(TAG, "grayscale off")
        } catch (e: SecurityException) {
            lastError = "복원 실패: ${e.javaClass.simpleName}"
        }
    }

    companion object {
        // 앱 컨텍스트만 들고 있어 Activity가 새지 않는다(프로세스 수명 객체).
        @SuppressLint("StaticFieldLeak")
        private var shared: SystemGrayscaleOutput? = null

        /** 일반 개입 층이 쓰는 프로세스 단일 객체. 화면 회전 뒤에도 마지막 적용 상태를 기억해 설정을 다시 쓰지 않는다. */
        @Synchronized
        fun shared(context: Context): SystemGrayscaleOutput =
            shared ?: SystemGrayscaleOutput(context.applicationContext).also { shared = it }

        private const val TAG = "SystemGrayscale"
        const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
        private const val SETTING_ENABLED = "accessibility_display_daltonizer_enabled"
        private const val SETTING_MODE = "accessibility_display_daltonizer"
        /** daltonizer 모드 0 = 흑백(monochromacy). */
        private const val MODE_MONOCHROME = 0
        private const val PREFS = "system_grayscale"
        private const val KEY_SAVED = "saved"
        private const val KEY_PREV_ENABLED = "enabled"
        private const val KEY_PREV_MODE = "mode"
    }
}
