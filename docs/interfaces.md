# 개발 인터페이스 계약 (v1)

기준: [요구사항](requirements.md), [아키텍처](architecture.md), [데이터 계약](data-contract.md), [역할 분배](roles.md). **상태: 확정.** 이 문서는 개발자 간 경계를 함수·필드·요청 예시로 구체화한다. 여기에 명시한 Android 인터페이스와 클라이언트 RPC 이름·인자·성공 응답은 v1 계약이다. 구현과 실기기 검증은 진행 중이다.

## 1. 소유권과 공통 규칙

| 경계 | 제공자 | 사용자 | 소유권 |
| --- | --- | --- | --- |
| Android 상태·명령 | A | B | A: 트리거·세션·로컬 기록, B: 화면 효과·자세 유지 시간 |
| 데이터 적재·조회 | C | A/B | C: DB 스키마·RPC·접근 정책, A: 업로드·단계 조회, B: 후보 조회·선택 UI |
| 침대 분류 모델 | C | A | C: 모델·전처리·버전, A: 최근 10개 원시 샘플 전달·`UNKNOWN` 처리 |

- 서버로 보내는 샘플·이벤트·오류에는 집 좌표, GPS 좌표, `isAtHome`, 지오펜스 출입 시각, 자유 입력·디버그 문자열을 넣지 않는다.
- `occurred_at`은 기기에서 생성한 UTC 시각, `received_at`은 서버 최초 적재 시각이다. Android는 `received_at`을 보내지 않는다. 재전송에는 최초 UUID를 그대로 쓴다.
- API 예시는 필드 계약을 보여준다. 실제 호스트와 키는 환경별로 주입한다. Android에는 **publishable key만** 포함하고 secret/service key를 포함하지 않는다.
- 이 설계에는 사용자 인증이 없다. `participant_id` 필터와 후보 소유권 검사는 요청자가 본인임을 증명하지 못한다. C는 실험 데이터의 노출 범위와 Data API 권한을 실험 시작 전에 검토해야 한다.

## 2. A ↔ B: Android 내부 계약

아래 Kotlin은 A/B 계약이다. 현재 코드는 [`AppContract.kt`](../app/src/main/java/com/example/posturetosleep/core/AppContract.kt)에 정의되어 있다. UI는 `AppState`를 읽고, 변경은 `AppCommand`로 요청한다. B는 A의 상태 객체를 직접 수정하지 않는다. Android 모듈 분할은 이 계약의 범위에 포함하지 않는다.

```kotlin
enum class HomeState { HOME, AWAY, UNKNOWN }
enum class BedState { IN_BED, OUT_OF_BED, UNKNOWN }
enum class ExperimentPhase { MEASURING, ANALYZING, FAILED, INTERVENING }
enum class SessionState { IDLE, CONFIRMATION, ACTIVE, PAUSED, CANCELLED_TODAY, CLOSED }
enum class InterventionStage { GUIDING, OBSCURING }

data class GravityVector(val x: Double, val y: Double, val z: Double) // m/s², 기기 축 원시 값
data class AppState(
    val phase: ExperimentPhase?, // null = 서버 조회·캐시 모두 없음
    val home: HomeState,
    val bed: BedState,
    val gravity: GravityVector?,
    val triggerSatisfied: Boolean,
    val session: SessionState,
    val sessionId: String?, // UUID; CONFIRMATION 이전·거절 시 null
    val selectedCandidateId: String? // 미선택이면 null
)

sealed interface AppCommand {
    data object AcceptIntervention : AppCommand
    data object DeclineIntervention : AppCommand
    data object Pause : AppCommand
    data object Resume : AppCommand
    data object CancelToday : AppCommand
    data class StageChanged(
        val from: InterventionStage,
        val to: InterventionStage
    ) : AppCommand
    data object TargetPostureHeld : AppCommand // B의 30초 판정 후 전달
    data class CandidateSelected(val candidateId: String) : AppCommand // 서버 저장 성공 후 전달
}

interface AppCore {
    val state: kotlinx.coroutines.flow.StateFlow<AppState>
    suspend fun dispatch(command: AppCommand)
}
```

**호출 예시:** `CONFIRMATION` 상태에서 B가 `AcceptIntervention`을 보내면 A가 새 `session_id`를 만들고 `SESSION_STARTED`, `CONFIRMATION_RESPONDED(response=ACCEPT)`, `INTERVENTION_STARTED`를 로컬에 기록한 뒤 `ACTIVE`를 발행한다. `DeclineIntervention`이면 세션을 만들지 않고 `CONFIRMATION_RESPONDED(response=DECLINE)`를 기록하며 10분 후 조건을 재평가한다.

**일시정지 예시:** B가 `Pause`를 보내면 A는 `PAUSED`를 발행하고 센서 수집·화면 꺼짐 30분 타이머를 멈춘다. B는 이 상태에서 화면 효과·자세 유지 30초 타이머를 멈춘다. `Resume` 시 A는 같은 `session_id`로 현재 조건을 재평가하고 화면 꺼짐 타이머를 0부터 시작한다. B도 자세 유지 타이머와 가림 진행률을 0으로 초기화한다. `PAUSED` 중 화면 꺼짐은 세션을 종료하지 않는다.

**당일 취소 예시:** `CancelToday`에 대해 A는 `INTERVENTION_CANCELLED_TODAY`, `SESSION_ENDED(end_reason=CANCELLED_TODAY)`를 같은 세션에 기록하고 당일 수집·개입을 멈춘다. B는 `CANCELLED_TODAY`를 받아 화면 효과를 해제한다. 화면 꺼짐 30분 종료 판정은 A가 `ACTIVE`에서만 한다.

명령은 현재 상태에서 허용될 때만 적용한다. 예를 들어 `PAUSED`가 아닌 상태의 `Resume`과 이미 종료된 세션의 `Pause`는 상태·이벤트를 바꾸지 않는다. B가 후보 선택 저장에 성공한 뒤 `CandidateSelected`를 보내면 A는 선택 상태를 갱신하고 `POSTURE_SELECTED`를 로컬에 기록한다.

**분류 모델 경계:** A는 최근 10초의 1초 간격 중력 벡터 10개를 시간순으로 C의 모델 어댑터에 전달한다. 반환값은 `IN_BED`/`OUT_OF_BED`이며 입력 부족·센서 오류·추론 오류 시 A가 `UNKNOWN`으로 처리한다. C는 모델 파일, 모델 버전, 입력 텐서 형식과 내부 전처리 계산을 A에게 전달한다.

## 3. Android ↔ Supabase: 공통 HTTP 계약

기본 경로는 `https://<project-ref>.supabase.co/rest/v1`이다. 아래 예시에는 공통 헤더 `apikey: <publishable-key>`와 `Content-Type: application/json`을 생략했다. 성공 응답 예시는 `Prefer: return=representation`을 사용한다. 함수는 `POST /rest/v1/rpc/<name>`에 인자명을 키로 한 JSON을 보낸다.

### 3.1 등록·측정 시작 (B UI → C, 성공 결과 → A 로컬 저장)

```http
POST /rest/v1/participants?select=participant_id,experiment_phase,measurement_started_at
Prefer: return=representation

{"participant_id":"p-001","target_bedtime":"23:30:00","wake_time":"07:00:00"}
```

```json
[{"participant_id":"p-001","experiment_phase":"MEASURING","measurement_started_at":null}]
```

중복 ID는 DB의 `participant_id` 고유 제약으로 막는다. `409`/`23505`이면 B가 다른 ID를 입력하도록 안내한다. 로컬 집 위치·필수 시각 설정을 끝낸 뒤 `POST /rest/v1/rpc/start_measurement`에 `{"p_participant_id":"p-001"}`을 보내 서버가 `measurement_started_at`을 최초 1회만 설정하고 그 값을 반환한다. A는 성공한 시작 시각을 저장한다. 집 좌표는 이 요청에도 넣지 않는다.

### 3.2 샘플 적재 (A → C)

```http
POST /rest/v1/sensor_samples?select=sample_id,received_at
Prefer: return=representation

[
  {"sample_id":"5e57e548-fba5-48c8-8956-246e1565d535","participant_id":"p-001","session_id":null,"occurred_at":"2026-11-25T14:00:00Z","gravity_x":0.12,"gravity_y":9.71,"gravity_z":-0.63,"illuminance_lux":null,"collection_phase":"MEASURING","schema_version":1},
  {"sample_id":"da6c0a16-2d39-44a0-9cc6-558b19bb83e0","participant_id":"p-001","session_id":null,"occurred_at":"2026-11-25T14:00:01Z","gravity_x":0.10,"gravity_y":9.72,"gravity_z":-0.61,"illuminance_lux":0.8,"collection_phase":"MEASURING","schema_version":1}
]
```

```json
[{"sample_id":"5e57e548-fba5-48c8-8956-246e1565d535","received_at":"2026-11-25T14:00:04Z"},{"sample_id":"da6c0a16-2d39-44a0-9cc6-558b19bb83e0","received_at":"2026-11-25T14:00:04Z"}]
```

A는 요청당 최대 100개를 `insert`하고, 서버에서 확인한 UUID만 로컬 전송 완료로 표시한다. 반환 컬럼은 C가 실제 SELECT 권한에 맞춰 `?select=sample_id,received_at`으로 제한해도 된다. 중력 센서 미지원이면 샘플을 만들지 않고 `SENSOR_UNAVAILABLE` 이벤트를 기록한다.

### 3.3 이벤트 적재 (A → C)

```http
POST /rest/v1/intervention_events?select=event_id,received_at
Prefer: return=representation

[
  {"event_id":"73d77fb8-70ee-49c8-9578-fad8ea1a4951","participant_id":"p-001","session_id":null,"event_type":"CONFIRMATION_SHOWN","occurred_at":"2026-11-25T14:05:00Z","payload":{},"schema_version":1},
  {"event_id":"9634aa0f-b739-4071-b6bc-ea0c8db37f88","participant_id":"p-001","session_id":"d69992eb-3e7a-4de9-bdd0-125744f6bf28","event_type":"CONFIRMATION_RESPONDED","occurred_at":"2026-11-25T14:05:10Z","payload":{"response":"ACCEPT"},"schema_version":1}
]
```

**성공 응답 예시:** `[{"event_id":"73d77fb8-70ee-49c8-9578-fad8ea1a4951","received_at":"2026-11-25T14:05:12Z"},{"event_id":"9634aa0f-b739-4071-b6bc-ea0c8db37f88","received_at":"2026-11-25T14:05:12Z"}]`.

서버는 `received_at`을 최초 적재 시 부여한다. 측정 기간의 모든 선행 샘플 업로드가 확인되면 A가 `MEASUREMENT_UPLOAD_COMPLETED` 이벤트를 로컬에 만들고 업로드한다. 화면 켜짐·꺼짐은 샘플 필드가 아니라 `SCREEN_TURNED_ON`/`SCREEN_TURNED_OFF` 이벤트로 보낸다.

### 3.4 중복·충돌·일반 오류 (C → A)

```json
{"code":"23505","details":"Key (sample_id) already exists.","hint":null,"message":"duplicate key value violates unique constraint"}
```

`409`/`23505` 예시다. A는 충돌한 UUID를 `GET /rest/v1/sensor_samples?sample_id=eq.<uuid>&select=...`로 조회해 `received_at`을 제외한 전송 필드를 비교한다. **같으면** 이미 적재된 것으로 완료 처리하고 **다르면** 충돌로 기록하며 로컬 원본을 보존한다. 같은 배치의 다른 UUID는 성공이 확인되기 전까지 대기 상태로 두고 재전송한다. `intervention_events`도 `event_id`로 동일하게 처리한다. 네트워크·서버 오류는 UUID를 유지한 채 재시도한다. 이 경로에 필요한 최소 조회 권한은 C가 제공한다.

### 3.5 단계·후보 조회와 선택 (C → A/B, B → C)

```http
GET /rest/v1/participants?participant_id=eq.p-001&select=participant_id,experiment_phase,phase_updated_at,selected_candidate_id
GET /rest/v1/posture_candidates?participant_id=eq.p-001&select=candidate_id,representative_gravity_x,representative_gravity_y,representative_gravity_z,frequency,last_observed_on,analysis_version&order=frequency.desc,last_observed_on.desc,candidate_id.asc
```

```json
[{"candidate_id":"c63aa5a2-1014-4f0b-a0d2-d04b103c6fd0","representative_gravity_x":0.1,"representative_gravity_y":9.7,"representative_gravity_z":-0.6,"frequency":1200,"last_observed_on":"2026-11-25","analysis_version":"v1"}]
```

A는 단계 조회 성공 시 캐시를 갱신한다. 실패·오프라인에는 캐시가 `INTERVENING`일 때만 개입을 허용한다. B는 `selected_candidate_id = null`이면 위 정렬의 첫 후보를 기본값으로 보여준다. 후보가 0개면 개입을 시작하지 않는다.

```http
POST /rest/v1/rpc/select_posture_candidate

{"p_participant_id":"p-001","p_candidate_id":"c63aa5a2-1014-4f0b-a0d2-d04b103c6fd0"}
```

**성공 응답:** `{"selected_candidate_id":"c63aa5a2-1014-4f0b-a0d2-d04b103c6fd0"}`. C의 `select_posture_candidate` RPC는 `(participant_id, candidate_id)` 소유 관계를 DB에서 검사한다. B는 성공 응답 뒤에만 `CandidateSelected`를 A에게 보내고 선택을 확정한다. 다른 참여자의 후보·존재하지 않는 후보는 오류로 거부하며 B는 선택 상태를 바꾸지 않는다.

### 3.6 분석 완료 (C 워커 → DB)

워커는 `MEASUREMENT_UPLOAD_COMPLETED`를 확인한 참여자만 분석한다. `flock`으로 중복 실행을 막고, `ANALYZING` 진입 전에 시도 횟수를 기록한다. 후보 1개 이상을 얻었을 때만 **하나의 PostgreSQL 함수 호출**에서 후보 저장과 `INTERVENING` 변경을 함께 완료한다. 워커 내부 함수의 인자는 `p_participant_id`, `p_analysis_version`, `p_candidates`로 정의한다. 실패나 후보 0개는 `FAILED`와 오류·시도 횟수를 기록하고 총 3회까지만 재시도한다. 이 함수에 대한 Android 실행 권한은 부여하지 않는다.

## 4. 구현·검증 항목

- [ ] C: 확정된 클라이언트 RPC 이름·인자·성공 응답을 SQL 마이그레이션에 구현하고 최소 권한과 중복 조회 경로를 검증
- [ ] A/C: 100건 배치 부분 실패 시 대기 UUID와 재전송 동작을 통합 테스트로 확인
- [ ] C/A: BedClassifier 텐서 형식, 내부 전처리 계산, 버전, Android 추론 결과 예시 인계
- [ ] 실기기: 지오펜스 초기 진입·권한 철회, 백그라운드 수집, 화면 효과 범위 검증

API 경로와 오류 코드의 기술적 근거: [Supabase Data REST API](https://supabase.com/docs/guides/api), [PostgREST RPC](https://docs.postgrest.org/en/stable/references/api/functions.html), [Supabase 오류 코드](https://supabase.com/docs/guides/api/rest/postgrest-error-codes), [Supabase API 보안](https://supabase.com/docs/guides/api/securing-your-api).
