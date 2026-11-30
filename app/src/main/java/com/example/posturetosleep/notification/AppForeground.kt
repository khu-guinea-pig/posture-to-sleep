package com.example.posturetosleep.notification

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 시작(started)된 Activity 수로 앱이 화면에 보이는지 센다. 순수 로직이라 JVM에서 시험한다. */
class ForegroundCounter {
    private var started = 0

    /** Activity가 시작됐다. 반환값은 지금 포그라운드인지. */
    fun onStarted(): Boolean { started++; return isForeground }

    /** Activity가 멈췄다. 짝이 맞지 않는 호출이 와도 0 아래로 내려가지 않는다. */
    fun onStopped(): Boolean { if (started > 0) started--; return isForeground }

    val isForeground: Boolean get() = started > 0
}

/**
 * 앱이 포그라운드인지 알려 주는 프로세스 전역 상태. PostureToSleepApp이 한 번 [register]한다.
 * 화면 회전처럼 stop→start가 짧게 겹칠 때 순간적으로 false가 될 수 있으므로, 쓰는 쪽에서 false 전환을
 * 잠깐 기다린다(ConfirmationNotificationController).
 */
object AppForeground {
    private val counter = ForegroundCounter()
    private val _inForeground = MutableStateFlow(false)
    val inForeground: StateFlow<Boolean> = _inForeground

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { _inForeground.value = counter.onStarted() }
            override fun onActivityStopped(activity: Activity) { _inForeground.value = counter.onStopped() }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
