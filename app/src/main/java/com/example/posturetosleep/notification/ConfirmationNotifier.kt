package com.example.posturetosleep.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.example.posturetosleep.R

/** 확인 알림의 상수. B(UI)가 알림 탭으로 열렸는지 알아볼 때 [EXTRA_OPEN_CONFIRMATION]을 쓴다. */
object ConfirmationNotification {
    /** 알림을 눌러 연 intent에 붙는 Boolean extra. 확인 카드 표시는 AppState.session으로 정해지므로 보조 신호다. */
    const val EXTRA_OPEN_CONFIRMATION = "open_confirmation"
    const val CHANNEL_ID = "intervention_confirm"
    const val NOTIFICATION_ID = 2 // 1은 수집 서비스 알림
}

/** 개입 확인 알림을 띄우고 지우는 Android 어댑터. 수락·거절 버튼은 두지 않는다(B의 확인 화면을 거친다). */
class ConfirmationNotifier(context: Context) {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    /** 앱 알림이 허용돼 있고 개입 확인 채널이 꺼지지 않았는가. 채널이 없으면 먼저 만든다. */
    fun canNotify(): Boolean {
        ensureChannel()
        val channelOn = manager.getNotificationChannel(ConfirmationNotification.CHANNEL_ID)
            ?.importance != NotificationManager.IMPORTANCE_NONE
        return manager.areNotificationsEnabled() && channelOn
    }

    /** 알림을 띄운다. 불가능하면 조용히 건너뛰고 로그만 남긴다. 띄웠으면 true. */
    fun show(): Boolean {
        if (!canNotify()) {
            Log.i(TAG, "확인 알림 건너뜀: 알림 꺼짐")
            return false
        }
        // 앱 화면(MainActivity)을 이름으로 명시해 연다(B 클래스를 import하지 않는다). debug 빌드에는 런처가
        // 둘(MainActivity·DebugActivity)이라 기본 실행 intent는 DebugActivity로 갈 수 있다(팀 협의로 명시 방식 채택).
        // 이름이 해석되지 않으면(클래스 이동 등) 기존 런처 intent로 대신한다.
        val main = Intent().setClassName(context, MAIN_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val mainExists = try {
            context.packageManager.getActivityInfo(ComponentName(context, MAIN_ACTIVITY), 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        val launch = main.takeIf { mainExists }
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launch == null) {
            Log.w(TAG, "확인 알림 건너뜀: 실행 intent 없음")
            return false
        }
        launch.putExtra(ConfirmationNotification.EXTRA_OPEN_CONFIRMATION, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(context, ConfirmationNotification.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(context.getString(R.string.confirmation_notification_title))
            .setContentText(context.getString(R.string.confirmation_notification_text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false) // 재알림도 소리·진동으로 다시 알린다
            .build()
        manager.notify(ConfirmationNotification.NOTIFICATION_ID, notification)
        Log.i(TAG, "확인 알림 표시")
        return true
    }

    fun cancel() = manager.cancel(ConfirmationNotification.NOTIFICATION_ID)

    private fun ensureChannel() {
        // 이미 있으면 사용자가 바꾼 설정을 덮어쓰지 않는다
        manager.createNotificationChannel(
            NotificationChannel(
                ConfirmationNotification.CHANNEL_ID,
                context.getString(R.string.confirmation_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    private companion object {
        const val TAG = "PTS"
        /** 알림을 누르면 열 앱 화면(B). */
        const val MAIN_ACTIVITY = "com.example.posturetosleep.ui.MainActivity"
    }
}
