package com.example.posturetosleep.notification

import com.example.posturetosleep.core.AppClock
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.SystemAppClock
import com.example.posturetosleep.sensing.DeviceInputs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * 세션 상태와 앱 포그라운드 여부를 [ConfirmationNotificationRule]에 넘겨 알림을 띄우고 지우고,
 * [ConfirmationRecheckRule]로 놓친 알림을 다시 알리거나 해제한다.
 * 수집 서비스가 AppCore 상태를 구독하는 자리에서 한 번 [start]한다.
 */
class ConfirmationNotificationController(
    private val notifier: ConfirmationNotifier,
    private val foreground: StateFlow<Boolean> = AppForeground.inForeground,
    private val triggerSatisfied: StateFlow<Boolean> = DeviceInputs.triggerSatisfied,
    private val clock: AppClock = SystemAppClock
) {
    private val rule = ConfirmationNotificationRule()
    private val recheck = ConfirmationRecheckRule()

    /** [expireConfirmation]은 `CONFIRMATION`을 이벤트 없이 `IDLE`로 해제하는 호출(AppCoreImpl.expireConfirmation). */
    fun start(scope: CoroutineScope, session: Flow<SessionState>, expireConfirmation: suspend () -> Unit) {
        val settledForeground = foreground.settled()
        scope.launch {
            combine(session, settledForeground) { s, fg -> s to fg }.distinctUntilChanged().collect { (s, fg) ->
                // 알림 가능 여부는 상태가 바뀔 때마다 새로 본다(사용자가 설정에서 껐다 켰을 수 있다).
                when (rule.onInputs(s, fg, notifier.canNotify())) {
                    NotificationAction.SHOW -> notifier.show()
                    NotificationAction.CANCEL -> notifier.cancel()
                    NotificationAction.NONE -> Unit
                }
            }
        }
        scope.launch {
            val ticks = flow { while (true) { emit(Unit); delay(RECHECK_TICK_MS) } }
            combine(session, settledForeground, ticks) { s, fg, _ -> s to fg }.collect { (s, fg) ->
                val action = recheck.onTick(clock.elapsedMs(), s, fg, triggerSatisfied.value)
                ConfirmationRecheck.status.value = recheck.status
                when (action) {
                    RecheckAction.RENOTIFY -> notifier.show()
                    RecheckAction.EXPIRE -> {
                        notifier.cancel()
                        expireConfirmation()
                    }
                    RecheckAction.NONE -> Unit
                }
            }
        }
    }

    companion object {
        /** 포그라운드 → 백그라운드 전환을 이만큼 기다린 뒤 반영한다(화면 회전 때 순간적인 false를 거른다). */
        const val BACKGROUND_SETTLE_MS = 1_000L

        /** 재확인 규칙을 평가하는 주기. 간격은 분 단위라 1초면 충분하다. */
        const val RECHECK_TICK_MS = 1_000L

        /** true는 바로, false는 [BACKGROUND_SETTLE_MS] 동안 그대로일 때만 내보낸다. */
        internal fun Flow<Boolean>.settled(): Flow<Boolean> = transformLatest { fg ->
            if (!fg) delay(BACKGROUND_SETTLE_MS)
            emit(fg)
        }
    }
}
