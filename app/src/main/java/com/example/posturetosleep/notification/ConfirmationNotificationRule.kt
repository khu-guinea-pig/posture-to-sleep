package com.example.posturetosleep.notification

import com.example.posturetosleep.core.SessionState

/** 알림을 띄울지 지울지 아무것도 하지 않을지. */
enum class NotificationAction { NONE, SHOW, CANCEL }

/**
 * 개입 확인 알림을 언제 띄우고 지울지 정하는 순수 규칙.
 *
 * "보여야 함" = 세션이 `CONFIRMATION`이고, 앱이 포그라운드가 아니고, 알림이 가능할 때.
 * 이 값이 false→true로 바뀔 때만 한 번 띄우고(같은 상태에서 다시 띄우지 않는다), true→false로 바뀌면 지운다.
 * 수락·거절·종료·날짜 경계 초기화로 `CONFIRMATION`을 벗어나는 경우와 사용자가 앱을 열어 포그라운드가 된
 * 경우가 모두 true→false다. 거절 10분 뒤 `CONFIRMATION`에 다시 들어오면 그 사이 false를 거쳤으므로 새로 띄운다.
 *
 * 알림 자체는 새 이벤트를 기록하지 않는다(CONFIRMATION_SHOWN은 상태 머신이 이미 기록한다).
 */
class ConfirmationNotificationRule {
    private var shown = false

    fun onInputs(session: SessionState, appInForeground: Boolean, canNotify: Boolean): NotificationAction {
        val shouldShow = session == SessionState.CONFIRMATION && !appInForeground && canNotify
        val action = when {
            shouldShow && !shown -> NotificationAction.SHOW
            !shouldShow && shown -> NotificationAction.CANCEL
            else -> NotificationAction.NONE
        }
        shown = shouldShow
        return action
    }
}
