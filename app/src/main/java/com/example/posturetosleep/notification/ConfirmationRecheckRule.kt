package com.example.posturetosleep.notification

import com.example.posturetosleep.core.DECLINE_RETRY_DELAY_MS
import com.example.posturetosleep.core.SessionState
import kotlinx.coroutines.flow.MutableStateFlow

/** 확인 시점에 할 일. */
enum class RecheckAction { NONE, RENOTIFY, EXPIRE }

/** 재확인 상태를 디버그 화면에 보이기 위한 값. */
data class RecheckStatus(
    /** 지금까지 다시 띄운 알림 수(처음 알림은 제외). */
    val renotifications: Int = 0,
    /** 다음 확인 시각(단조 시계 ms). 세던 중이 아니면 null. */
    val nextCheckAtMs: Long? = null
)

/**
 * 재확인 간격과 상태. 기본 간격은 거절 후 재평가 대기(10분)와 같다. debug 빌드가 시험하려고 [overrideMs]로 줄인다.
 */
object ConfirmationRecheck {
    const val DEFAULT_INTERVAL_MS = DECLINE_RETRY_DELAY_MS

    /** 재알림은 처음 알림 뒤 최대 이만큼. */
    const val MAX_RENOTIFICATIONS = 2

    /** null이면 기본값을 쓴다. */
    @Volatile
    var overrideMs: Long? = null

    val intervalMs: Long get() = overrideMs ?: DEFAULT_INTERVAL_MS

    /** 컨트롤러가 갱신하는 현재 재확인 상태. 디버그 화면이 읽는다. */
    val status = MutableStateFlow(RecheckStatus())
}

/**
 * 놓친 확인 알림을 다시 알리거나 해제하는 순수 규칙. 한 번의 `CONFIRMATION` 동안:
 * - 앱이 백그라운드이면 [intervalMs]마다 조건을 확인한다(포그라운드면 세지 않고, 백그라운드로 돌아오면 다시 센다).
 * - 확인 시점에 조건이 충족이면 재알림(최대 [ConfirmationRecheck.MAX_RENOTIFICATIONS]번, 이후는 조용히 확인만),
 *   충족이 아니면 EXPIRE(확인 대기 해제).
 * - `CONFIRMATION`을 벗어나면 타이머와 횟수를 모두 비운다.
 * 시간은 단조 시계 ms다. 처음 알림은 [ConfirmationNotificationRule]이 띄우므로 이 규칙은 세지 않는다.
 */
class ConfirmationRecheckRule(private val intervalMs: () -> Long = { ConfirmationRecheck.intervalMs }) {
    private var baseMs: Long? = null
    private var renotifications = 0

    val status: RecheckStatus
        get() = RecheckStatus(renotifications, baseMs?.let { it + intervalMs() })

    fun onTick(nowMs: Long, session: SessionState, appInForeground: Boolean, triggerSatisfied: Boolean): RecheckAction {
        if (session != SessionState.CONFIRMATION) {
            baseMs = null
            renotifications = 0
            return RecheckAction.NONE
        }
        if (appInForeground) {
            baseMs = null
            return RecheckAction.NONE
        }
        val base = baseMs ?: nowMs.also { baseMs = it }
        if (nowMs - base < intervalMs()) return RecheckAction.NONE
        baseMs = nowMs
        return when {
            !triggerSatisfied -> RecheckAction.EXPIRE
            renotifications < ConfirmationRecheck.MAX_RENOTIFICATIONS -> {
                renotifications++
                RecheckAction.RENOTIFY
            }
            else -> RecheckAction.NONE
        }
    }
}
