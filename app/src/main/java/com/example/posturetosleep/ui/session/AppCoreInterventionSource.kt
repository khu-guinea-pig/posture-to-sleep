package com.example.posturetosleep.ui.session

import android.content.Context
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.ui.intervention.PostureInput
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 일반 사용자 경로의 개입 입력: main `AppCore`의 상태를 읽고 명령을 전달한다.
 *
 * Activity·View·Context를 들고 있지 않고 프로세스 수명의 스코프를 쓴다. 그래서 화면 회전 때
 * [InterventionDriver]를 이 source와 함께 그대로 넘길 수 있다(명령 재발행 없음).
 *
 * `AppState`에 없는 값([sessionTarget]·[hold]·[screenOn]·[postureInput])은 이후 단계에서 B 쪽에서 연결한다.
 */
class AppCoreInterventionSource(
    private val core: AppCore,
    private val scope: CoroutineScope
) : InterventionSource {
    override fun state(): AppState = core.state.value

    override fun dispatch(command: AppCommand) {
        scope.launch { core.dispatch(command) }
    }

    override fun sessionTarget(): ZonedDateTime? = null

    override fun hold(): HoldStatus = HoldStatus.NotConnected

    /** 화면 켜짐 연결 전의 기본값이며 측정값이 아니다. */
    override fun screenOn(): Boolean = true

    override fun postureInput(): PostureInput? = null

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var shared: AppCoreInterventionSource? = null

        @Synchronized
        fun get(context: Context): AppCoreInterventionSource =
            shared ?: AppCoreInterventionSource(AppCoreProvider.get(context), scope).also { shared = it }
    }
}
