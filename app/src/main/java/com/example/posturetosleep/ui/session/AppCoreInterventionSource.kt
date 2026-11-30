package com.example.posturetosleep.ui.session

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.intervention.PostureInput
import com.example.posturetosleep.ui.main.UiStores
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 일반 사용자 경로의 개입 입력: main `AppCore`의 상태를 읽고 명령을 전달한다.
 *
 * Activity·View를 들고 있지 않고 프로세스 수명의 스코프를 쓴다. 그래서 화면 회전 때
 * [InterventionDriver]를 이 source와 함께 그대로 넘길 수 있다(명령 재발행 없음).
 *
 * `AppState`에 없는 값은 B 쪽에서 채운다(main 계약은 바꾸지 않는다):
 * - [postureInput]: `AppState.gravity`(수집 서비스가 1초마다 채움) + 지금 화면 회전. 회전 벡터는 계약에 없어 null
 *   → 판정기는 중력 방식([com.example.posturetosleep.ui.intervention.JudgeMethod.GRAVITY])으로 판정한다.
 * - [screenOn]: 화면 켜짐(`PowerManager.isInteractive`). 센서를 새로 읽지 않는다.
 * - [sessionTarget]: 세션이 시작될 때 기기 수면 일정으로 이번 구간의 날짜가 붙은 목표 취침 시각을 한 번 정한다.
 * - [hold]: [HoldTracker]가 판정값으로 30초 유지를 센다.
 */
class AppCoreInterventionSource(
    private val core: AppCore,
    private val scope: CoroutineScope,
    private val bedtime: () -> BedtimeSettings,
    private val isScreenOn: () -> Boolean,
    private val displayRotation: () -> Int,
    private val wallClock: () -> ZonedDateTime = { ZonedDateTime.now(SleepWindows.ZONE) },
    private val tracker: HoldTracker = HoldTracker()
) : InterventionSource {
    private var targetSessionId: String? = null

    /** 마지막 판정값(개발자 모드 표시용). */
    var lastEquivalentDegrees: Double? = null
        private set
    private var target: ZonedDateTime? = null

    override fun state(): AppState = core.state.value

    override fun dispatch(command: AppCommand) {
        scope.launch { core.dispatch(command) }
    }

    override fun sessionTarget(): ZonedDateTime? {
        val st = state()
        if (st.session != SessionState.ACTIVE && st.session != SessionState.PAUSED) {
            targetSessionId = null
            target = null
            return null
        }
        if (st.sessionId != targetSessionId || target == null) {
            targetSessionId = st.sessionId
            target = SleepWindows.current(bedtime(), wallClock())?.target
        }
        return target
    }

    override fun hold(): HoldStatus = tracker.status

    override fun onJudgement(equivalentDegrees: Double?, nowMono: Long) {
        lastEquivalentDegrees = equivalentDegrees
        val st = state()
        tracker.update(st.session, st.sessionId, screenOn(), equivalentDegrees, nowMono)
    }

    override fun screenOn(): Boolean = isScreenOn()

    override fun postureInput(): PostureInput? = state().gravity?.let { PostureInput(it, null, displayRotation()) }

    companion object {
        private var shared: AppCoreInterventionSource? = null

        @Synchronized
        fun get(context: Context): AppCoreInterventionSource {
            shared?.let { return it }
            val app = context.applicationContext
            val power = app.getSystemService(PowerManager::class.java)
            val displays = app.getSystemService(DisplayManager::class.java)
            val bedtimeStore = UiStores.get(app).bedtime
            return AppCoreInterventionSource(
                core = AppCoreProvider.get(app),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), // 프로세스 수명(취소하지 않음)
                bedtime = { bedtimeStore.load() },
                isScreenOn = { power?.isInteractive ?: true },
                displayRotation = { displays?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0 }
            ).also { shared = it }
        }
    }
}
