package com.example.posturetosleep.core

import android.content.Context
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.RoomCoreStore
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.sensing.DeviceInputs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 프로세스에서 하나뿐인 [AppCore]. 수집 서비스와 화면(B)이 같은 인스턴스를 공유해야 같은 세션 상태를 본다.
 *
 * - 화면(B)은 `AppCoreProvider.get(context)`로 [AppCore]를 얻어 `state`를 읽고 `dispatch`로 명령을 보낸다.
 * - 서비스는 [getStarted]로 구현체를 받는다. 저장된 세션 복구가 끝난 뒤에 돌려주므로, 복구 전의 빈 상태로
 *   샘플을 저장하는 일이 없다.
 *
 * `get`은 아무 스레드에서나 불러도 되고, 복구가 끝나기 전에는 `state`가 초기값(`IDLE`)일 수 있다.
 */
object AppCoreProvider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = CompletableDeferred<Unit>()
    private var instance: AppCoreImpl? = null

    fun get(context: Context): AppCore = impl(context)

    /** 저장된 세션 복구가 끝난 [AppCoreImpl]. 서비스가 틱에서 쓰는 내부 호출을 포함한다. */
    internal suspend fun getStarted(context: Context): AppCoreImpl {
        val core = impl(context)
        started.await()
        return core
    }

    @Synchronized
    private fun impl(context: Context): AppCoreImpl {
        instance?.let { return it }
        val app = context.applicationContext
        val core = AppCoreImpl(
            inputs = DeviceInputs,
            store = RoomCoreStore(AppDatabase.getInstance(app)),
            settings = createLocalSettingsStore(app),
            scope = scope,
            clock = SystemAppClock,
            ids = UuidIdGenerator
        )
        instance = core
        scope.launch {
            // 복구에 실패해도 서비스가 영원히 기다리지 않게 한다(빈 상태로 시작).
            try {
                core.start()
            } finally {
                started.complete(Unit)
            }
        }
        return core
    }
}
