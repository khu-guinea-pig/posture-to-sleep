package com.example.posturetosleep

import android.app.Application
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.data.PhaseSync
import com.example.posturetosleep.data.ScheduleHistory
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.data.sync.SyncScheduler
import com.example.posturetosleep.notification.AppForeground
import com.example.posturetosleep.sensing.ServiceAlarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 프로세스가 시작될 때 수집 서비스 알람을 다시 걸고(지금이 취침 구간 안이면 서비스도 켠다), 취침·기상 시각과
 * 실험 단계가 바뀔 때마다 갱신한다.
 *
 * 설정을 쓰는 곳(온보딩, 디버그 도구 등)마다 갱신 호출을 넣는 대신 저장소의 값을 관찰해서, 설정을 어디서
 * 바꾸든 같은 경로로 알람이 갱신되게 했다. 설정은 앱 프로세스 안에서만 바뀌므로 관찰로 빠지는 경우가 없다.
 */
class PostureToSleepApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        AppForeground.register(this) // 확인 알림은 앱이 백그라운드일 때만 띄운다
        ServiceAlarms.observeChanges(this, scope)
        ScheduleHistory.observe(this, scope) // 일정 변경 이력: 워커가 과거 밤을 그 당시 일정으로 나눈다
        // 저장된 세션 상태를 화면이 열리기 전에 복구해 둔다.
        AppCoreProvider.get(this)
        SyncScheduler.schedulePeriodic(this) // 3시간마다 로컬 샘플·이벤트를 서버로 올린다
        // 서버 단계 조회: 앱 시작 때, 그리고 온보딩 등록으로 참여자 ID가 저장되거나 바뀔 때
        scope.launch {
            createLocalSettingsStore(this@PostureToSleepApp).settings
                .map { it.participantId }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { PhaseSync.refreshOnce(this@PostureToSleepApp) }
        }
        // 백그라운드에 있던 앱이 다시 화면에 보일 때도 조회한다
        scope.launch {
            AppForeground.inForeground
                .drop(1)
                .filter { it }
                .collect { PhaseSync.refreshOnce(this@PostureToSleepApp) }
        }
    }
}
