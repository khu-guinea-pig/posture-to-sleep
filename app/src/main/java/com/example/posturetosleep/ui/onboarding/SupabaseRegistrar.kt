package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentApiException
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.ui.settings.BedtimeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 서버 참여자 등록(US-05, data-contract 7.2-1): `registerParticipant(ID, 취침, 기상)` 성공 → `startMeasurement(ID)`.
 *
 * - 중복 ID(409 또는 `23505`)는 [RegistrationStatus.DuplicateId] → 화면이 다른 ID를 입력하게 한다.
 * - 등록은 됐는데 측정 시작만 실패한 경우를 위해, 이 기기에서 등록에 성공한 ID를 [prefs]에 기억한다. 다시 시도할 때
 *   그 ID면 등록을 건너뛰고 측정 시작만 부른다(자기 등록을 중복 ID로 오인하지 않게). `start_measurement`는 다시 불러도
 *   처음 시각을 돌려준다.
 * - 결과는 메인 스레드에서 [ParticipantRegistrar.register]의 onResult로 돌려준다. 오류 안내에는 서버 본문을 넣지 않는다.
 */
class SupabaseRegistrar(
    private val api: ExperimentApi,
    private val prefs: UiPrefs,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) : ParticipantRegistrar {

    override fun register(participantId: String, settings: BedtimeSettings, onResult: (RegistrationStatus) -> Unit) {
        scope.launch { onResult(registerNow(participantId, settings)) }
    }

    suspend fun registerNow(participantId: String, settings: BedtimeSettings): RegistrationStatus {
        val bedtime = settings.commonBedtime ?: return RegistrationStatus.Failed("수면 일정이 없어요")
        val wake = settings.wakeTime ?: return RegistrationStatus.Failed("수면 일정이 없어요")
        return try {
            if (prefs.getString(KEY_SERVER_ID) != participantId) {
                try {
                    api.registerParticipant(participantId, BedtimeSettings.format(bedtime), BedtimeSettings.format(wake))
                } catch (e: ApiException) {
                    if (isDuplicate(e)) return RegistrationStatus.DuplicateId
                    throw e
                }
                prefs.putString(KEY_SERVER_ID, participantId)
            }
            RegistrationStatus.Registered(api.startMeasurement(participantId))
        } catch (e: ApiException) {
            RegistrationStatus.Failed("서버 오류(${e.statusCode})")
        } catch (e: NetworkException) {
            RegistrationStatus.Failed(if (e.isTimeout) "서버 응답 시간 초과" else "네트워크 연결 실패")
        } catch (e: ExperimentApiException) {
            RegistrationStatus.Failed("서버 응답 오류")
        }
    }

    companion object {
        private const val KEY_SERVER_ID = "server_registered_id"

        fun isDuplicate(e: ApiException): Boolean = e.code == "23505" || e.statusCode == 409
    }
}
