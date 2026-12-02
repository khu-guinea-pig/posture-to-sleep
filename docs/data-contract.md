# 데이터·API 규약

> 원문: [Notion 데이터 계약](https://app.notion.com/p/4211ce939b958108bed0d17bb5e64ded) · 가져온 시각: 2026-11-25T09:30:32.838Z

이 문서는 데이터·이벤트의 의미와 전송 불변 조건, Android 내부 명령 및 Supabase 호출의 순서·오류 처리를 정의한다. 테이블·필드·RPC 시그니처는 [SQL 마이그레이션](../supabase/migrations/)이, Android 타입·함수 시그니처는 [AppContract.kt](../app/src/main/java/com/example/posturetosleep/core/AppContract.kt)와 [ExperimentApi.kt](../app/src/main/java/com/example/posturetosleep/data/ExperimentApi.kt)가 기준이다. 제품 동작은 [제품 동작과 검증 기준](requirements.md), 상태 전이는 [시스템 구조와 상태 전이](architecture.md)를 따른다.

## 1. 데이터 범위와 저장 위치

| 데이터 | 저장·전송 위치 | 의미·생성 주체 |
| --- | --- | --- |
| 참여자 ID·취침/기상 설정 | Android · Supabase | 참여자 연결과 트리거 설정 · Android |
| 집 중심 좌표·지오펜스 반경·집 안/밖 상태 | Android 로컬 전용 | 집 안 여부 판정 · Android |
| 자세·조도 샘플 | Android 로컬 → Supabase | 측정·군집화·실험 분석 · Android |
| 세션·개입 이벤트 | Android 로컬 → Supabase | 개입 흐름 재구성 · Android |
| 업로드 오류·진단 | Android 로컬, 필요한 비위치 정보만 전송 | 누락·재시도 확인 · Android |
| 실험 단계·분석 이력 | Supabase | 단계 관리와 실패 확인 · 분석 워커 |
| 자세 후보·대표 중력 벡터 | Supabase → Android | 개인별 목표 자세 선택 · 분석 워커 |
| 참여자가 선택한 목표 자세 | Android · Supabase | 이후 개입의 기준 · Android |
| 침대 안/밖 판정 모델 | Android 앱에 내장 | 단말의 트리거 판정 · Python에서 별도 학습 |

집 좌표·실제 GPS 위치·집 안/밖 상태·지오펜스 출입 이력은 서버 데이터에 포함하지 않는다. 자세 후보는 서버에서 조회하지만 내장 판정 모델에는 다운로드 API나 모델 결과 수신 테이블을 두지 않는다.

## 2. 식별자와 시간의 의미

- 참여자 ID는 참여자가 정하며 서버에서 중복 등록을 막는다. 샘플·이벤트 UUID는 Android가 만들고 재전송에도 유지한다.
- 세션 ID는 개입 수락 시 만든다. 수락 전 알림·거절 사건과 일반 측정 샘플에는 세션 ID가 없다.
- `occurred_at`은 기기 시각을 그대로 기록하고, `received_at`은 서버가 최초 적재할 때 부여한다. 재전송으로 최초 수신 시각을 바꾸지 않는다. 기기 시계 오차는 분석에서 확인한다.
- 자세 유지·화면 꺼짐 지속 시간은 Android 단조 증가 시계로 판정한다. 재부팅 시 진행 중인 판정을 초기화하고 중단 사건을 기록한다.

## 3. 데이터 불변식

SQL이 강제하지 않는 규칙은 Android 또는 분석 워커가 보장한다.

### 3.1 참여자와 실험 시작

- 필수 취침·기상 시각과 로컬 집 위치를 설정한 뒤 ID와 두 시각을 서버에 등록한다. 집 좌표는 전송하지 않는다.
- 측정 시작 시각은 서버 시각으로 한 번 기록한다. 재호출·앱 재시작·설정 수정으로 바뀌지 않는다. 측정 기간은 이 시각부터 시작일(KST) 다음 첫 일요일 12:00(KST)까지이고, 이 종료 시각이 `measurement_ended_at`이다. 시작 요일이 달라도 모두 토요일 밤까지 측정하고 일요일 밤부터 개입한다.
- 취침·기상 시각의 등록과 변경은 서버 트리거가 `participant_schedule_history`에 서버 수신 시각과 함께 남긴다. 분석 워커는 샘플마다 그 시각에 유효했던 일정으로 밤을 나눈다. 앱은 `participants`의 현재 일정만 갱신한다.

### 3.2 센서 샘플

- 중력 벡터(m/s²)는 1초 간격으로 기록한다. 샘플마다 화면 회전 `display_rotation`(Android `Surface.ROTATION_*`, 0~3)을 함께 보내고, 중력은 그 회전으로 돌린 **화면 내용 축**(내용 오른쪽 +x, 위쪽 +y, 화면 밖 +z) 값으로 보낸다. 같은 몸 자세면 휴대폰을 세로·가로로 들어도 같은 값이 되게 하려는 것이다. 회전을 읽지 못하면 `display_rotation = NULL`이고 중력은 기기 축 원시 값이다. 자세 후보의 대표 벡터와 개입 중 목표 자세 판정도 같은 축을 쓴다([ContentAxes.kt](../app/src/main/java/com/example/posturetosleep/core/ContentAxes.kt)). 중력 센서(`TYPE_GRAVITY`)가 없는 기기는 가속도계 값을 저역 통과 필터로 걸러 대신 기록한다. 중력 센서와 가속도계가 모두 없거나 읽기에 실패하면 자세 샘플을 만들지 않고 `SENSOR_UNAVAILABLE`을 기록한다. 조도 결측은 NULL로 저장한다.
- 샘플마다 그 시점의 침대 판정 결과를 `bed_state`(`IN_BED`/`OUT_OF_BED`/`UNKNOWN`)로 함께 보낸다. 분석 워커는 측정 기간의 `IN_BED` 샘플만 군집화한다.
- 화면 켜짐·꺼짐은 샘플 필드가 아닌 상태 변경 이벤트다. 서버 샘플에 위치 좌표나 집 안/밖 상태를 넣지 않는다. 침대 판정 모델의 입력과 `UNKNOWN` 처리는 [시스템 구조와 상태 전이](architecture.md#2-android-내부-책임)를 따른다.

### 3.3 자세 후보와 선택

- 후보 ID를 다른 자세에 재사용하지 않는다.
- 선택한 후보는 해당 참여자 소유여야 한다. DB 함수가 검증하며 저장 성공 후에만 앱 선택 상태를 확정한다. 명시적 선택이 없을 때의 순서와 후보 0개 동작은 [US-08](requirements.md#us-08-목표-자세-후보-조회와-선택)을 따른다.

### 3.4 세션과 분석 이력

- 별도 세션 테이블은 두지 않고 이벤트의 세션 ID로 구간을 복원한다. 사건별 의미는 5절을 따른다.
- 분석 시도 번호는 최초 0, 재시도 1·2다. 실패 원인과 시도 횟수를 서버에서 확인할 수 있어야 한다. 성공 시 참여자 행의 재시도 횟수는 0으로 초기화하지만 시도 이력은 남긴다.
- 분석 이력의 기준은 `analysis_attempts`다. 참여자 행의 분석 컬럼은 앱 조회용 요약이며 워커 RPC가 시도 이력과 같은 트랜잭션에서 갱신한다. 단계 변경·분석 실패는 이벤트로 기록하지 않는다.

## 4. 분석 적재 경계

- `MEASUREMENT_UPLOAD_COMPLETED`는 측정 기간의 모든 선행 샘플 업로드가 확인된 뒤 전송한다. 충돌로 기록된 샘플은 서버에 같은 UUID의 행이 이미 있으므로 기다리지 않는다. 분석 워커는 이 사건이 확인된 참여자를 처리하고, payload의 `measurement_ended_at` 직전 72시간(목·금·토 밤)의 `MEASURING` 샘플만 군집화한다.
- 워커는 분석 전에 `start_analysis`로 시도를 기록하고 `ANALYZING`으로 전환한다. 후보를 하나 이상 얻은 경우에만 `complete_analysis`로 후보 저장과 `INTERVENING` 전환을 한 트랜잭션에서 완료하고, 실패·후보 0개는 `fail_analysis`로 시도 마감과 `FAILED` 전환을 함께 처리한다. 성공 후 자동 재분석이나 후보 교체는 하지 않는다. 실패·재시도의 상태 전이는 [시스템 구조와 상태 전이](architecture.md#51-실험-단계-supabase-저장-analysisworker-변경)를 따른다.

## 5. 이벤트 카탈로그

공통 컬럼의 타입은 [SQL 마이그레이션](../supabase/migrations/)을 따른다. 아래 표는 `schema_version = 1`의 `payload` 계약이다. 표의 키는 필수이며, 표시하지 않은 키는 넣지 않는다. `{}`는 빈 JSON 객체다. UUID는 UUID 형식 문자열, 시각은 시간대 오프셋을 포함한 ISO 8601 문자열, 정수는 JSON 정수다. `session_id`·`occurred_at` 등 공통 컬럼은 `payload`에 복제하지 않는다.


| event\_type | 발생 시점 | 필수 `payload` | 공통 컬럼·판정 규칙 |
| --- | --- | --- | --- |
| SESSION\_STARTED | 참여자가 개입을 수락한 시점 | `{}` | 새`session_id`를 설정하고 수락 시각을 `occurred_at`에 기록 |
| CONFIRMATION\_SHOWN | 개입 시작 여부 알림 표시 | `{}` | `session_id = NULL`; 표시 시각은 `occurred_at` |
| CONFIRMATION\_RESPONDED | 시작 수락·거절 | `response`: `ACCEPT` / `DECLINE` | 거절 시`session_id = NULL`, 수락 시 생성된 `session_id` |
| INTERVENTION\_STARTED | 참여자가 수락하여 개입 시작 | `target_candidate_id`: UUID | 수락으로 시작한 세션에 기록 |
| TARGET\_POSTURE\_HELD | 목표 자세를 30초 유지 | `held_duration_ms`: 30000 이상 정수 | 자세 유지 판정 시각을`occurred_at`에 기록 |
| INTERVENTION\_STAGE\_CHANGED | 개입 중 목표 자세 안/밖 전환(양방향) | `from_stage`, `to_stage`: `GUIDING` / `OBSCURING` | `GUIDING` = 목표 밖(흑백·안내), `OBSCURING` = 목표 안(모서리 가림). `from_stage`는 A가 기록한 직전 단계 |
| INTERVENTION\_PAUSED | 참여자가 일시정지 | `{}` | 수집·화면 효과·30초·30분 타이머 중단 |
| INTERVENTION\_RESUMED | 일시정지 해제 | `{}` | 같은 세션에서 재평가하고 타이머·가림 진행률 초기화 |
| INTERVENTION\_CANCELLED\_TODAY | 당일 개입·센서 수집 취소 | `{}` | 같은 세션에`SESSION_ENDED`도 기록 |
| SESSION\_ENDED | 화면 꺼짐 30분 지속 또는 당일 취소 | `end_reason`: `SCREEN_OFF_30_MIN` / `CANCELLED_TODAY` | 종료 시각은`occurred_at` |
| POSTURE\_SELECTED | 참여자가 자세 후보 선택 | `candidate_id`: UUID | 서버에 선택 저장 성공 후 기록 |
| SENSOR\_UNAVAILABLE | 중력 센서 미지원·읽기 실패·권한 철회 | `sensor_type`: `GRAVITY`; `reason`: `UNSUPPORTED` / `READ_ERROR` / `PERMISSION_REVOKED` | 자세 샘플은 만들지 않음. `READ_ERROR`는 센서 리스너 등록에 실패했거나 값이 10초 넘게 오지 않을 때이며, 같은 문제는 저장 조건이 열려 있는 동안 한 번만 기록한다. 중력 센서는 런타임 권한이 필요 없어서 `PERMISSION_REVOKED`는 현재 기록하지 않는다 |
| MEASUREMENT\_UPLOAD\_COMPLETED | 측정 기간 샘플 업로드가 모두 성공한 시점 | `measurement_started_at`, `measurement_ended_at`: 시각 | 워커 분석 시작 조건 |
| SCREEN\_TURNED\_ON | 스마트폰 화면이 켜질 때. 저장 구간이 시작될 때 이미 켜져 있으면 그 시각에 한 번 | `{}` | 변경 시각은`occurred_at` |
| SCREEN\_TURNED\_OFF | 스마트폰 화면이 꺼질 때. 저장 구간이 시작될 때 이미 꺼져 있으면 그 시각에 한 번 | `{}` | 변경 시각은`occurred_at` |
| TIMING\_INTERRUPTED | 재부팅으로 지속 시간 판정 초기화 | `reason`: `DEVICE_REBOOT`; `interrupted_timer_type`: `POSTURE_HOLD` / `SCREEN_OFF` | 중단 시각은`occurred_at` |
| UPLOAD\_FAILED | 전송 실패 | `error_code`: 문자열; `retry_count`: 0 이상 정수 | 위치 정보·자유 입력은 기록하지 않음 |

- 서버 이벤트에는 위치 판정값이나 지오펜스 출입 시각을 기록하지 않는다. 샘플과 이벤트 `payload`에 불필요한 디버그 메시지나 사용자 자유 입력을 포함하지 않는다.

## 6. 로컬 저장·동기화 계약

1. Android는 샘플·이벤트를 먼저 로컬에 기록한다. 집 좌표와 지오펜스 설정은 로컬 설정으로 따로 보관한다.
2. 전송 대상 레코드는 요청당 최대 100개씩 적재한다. 측정 기간에 하루 최소 한 번 업로드를 시도하고, 연결 복구 시 미전송 기록을 다시 보낸다. 고정 시각은 정하지 않는다.
3. 실패한 레코드는 원래 UUID로 재시도하며 성공 확인 전 삭제하지 않는다. 서버의 UUID 고유성 제약으로 중복 적재를 막는다.
4. 같은 UUID·같은 내용은 멱등한 성공으로, 같은 UUID·다른 내용은 충돌로 처리한다. `received_at`은 최초 적재 값으로 유지한다.
5. 업로드 실패 원인·횟수와 재시도 결과를 기록한다. 샘플·이벤트 적재는 기존 행을 건너뛰는 insert(`ON CONFLICT DO NOTHING`)만 사용하며, 기존 행을 덮어쓰는 upsert는 사용하지 않는다.

Android 로컬 저장에는 Room을, 기본 서버 적재 경로에는 Supabase PostgreSQL 테이블을 사용한다. 별도 Storage 파일 파이프라인이나 메시지 큐는 두지 않는다.

## 7. 호출 순서와 오류 처리

### 7.1 Android 내부 명령

내부 타입·명령은 [AppContract.kt](../app/src/main/java/com/example/posturetosleep/core/AppContract.kt), 모델 호출은 [BedClassifier.kt](../app/src/main/java/com/example/posturetosleep/core/BedClassifier.kt)가 기준이다. B는 `AppState`를 읽고 `AppCommand`로 요청한다. A가 발행한 상태와 기록한 사건이 관찰 가능한 결과다. 허용되지 않은 상태에서 받은 명령은 상태·이벤트를 바꾸지 않는다.

| 명령 | 기록·결과 |
| --- | --- |
| `AcceptIntervention` | 새 세션 ID를 만들고 `SESSION_STARTED`, `CONFIRMATION_RESPONDED(ACCEPT)`, `INTERVENTION_STARTED`를 기록한 뒤 `ACTIVE` 발행 |
| `DeclineIntervention` | 세션 없이 `CONFIRMATION_RESPONDED(DECLINE)` 기록, 10분 뒤 트리거 재평가 |
| `Pause` / `Resume` | `INTERVENTION_PAUSED` / `INTERVENTION_RESUMED` 기록. 지속 시간·가림 진행의 중단과 초기화는 [세션 상태](architecture.md#52-세션-상태-android)를 따른다. |
| `CancelToday` | 같은 세션에 `INTERVENTION_CANCELLED_TODAY`와 `SESSION_ENDED(CANCELLED_TODAY)` 기록; 화면 효과 해제 |
| `TargetPostureHeld` | `TARGET_POSTURE_HELD` 기록, 화면 가림 시작 |
| `StageChanged` | `INTERVENTION_STAGE_CHANGED` 기록. B는 목표 안/밖이 정해지거나 바뀔 때 보낸다. A는 `from`을 검사하지 않고 현재 단계와 `to`가 같으면 무시한다 |
| `CandidateSelected` | 후보 ID와 대표 X/Y/Z를 로컬에 저장하고 `selectedTarget` 갱신. 후보 선택 RPC 성공 후 `isExplicit = true`로 보내며 `POSTURE_SELECTED`를 기록한다. 선택하지 않아 기본 후보를 쓸 때는 `isExplicit = false`로 보내며 저장만 하고 이벤트는 기록하지 않는다. 이미 명시 선택이 있으면 기본 후보로 덮어쓰지 않는다. |

### 7.2 Android ↔ Supabase HTTP

호스트와 키는 환경별로 주입한다. 기본 경로는 `https://<project-ref>.supabase.co/rest/v1`이며 Android에는 publishable key만 포함한다. 요청·응답의 함수·DTO는 [ExperimentApi.kt](../app/src/main/java/com/example/posturetosleep/data/ExperimentApi.kt), 테이블·RPC 시그니처는 [SQL 마이그레이션](../supabase/migrations/)을 따른다.

| `ExperimentApi` 호출 | HTTP 경계 |
| --- | --- |
| `registerParticipant` / `startMeasurement` | `POST /participants` / `POST /rpc/start_measurement` |
| `updateSchedule` | `PATCH /participants?participant_id=eq.<id>` (`target_bedtime`, `wake_time`만) |
| `insertSamples` / `insertEvents` | `POST /sensor_samples` / `POST /intervention_events` |
| `findSamples` / `findEvents` | `GET /sensor_samples?sample_id=in.(…)` / `GET /intervention_events?event_id=in.(…)` |
| `getExperiment` / `getCandidates` | `GET /participants` / `GET /posture_candidates` |
| `selectCandidate` | `POST /rpc/select_posture_candidate` |

분석 워커는 HTTP API를 쓰지 않고 psycopg로 Postgres에 직접 연결한다. Raspberry Pi에는 IPv6 경로가 없으므로 IPv4를 지원하는 Supavisor session pooler로 접속하고, 접속 문자열은 Pi에만 둔다. 대상·샘플 조회는 SQL로, 워커 전용 `start_analysis`·`complete_analysis`·`fail_analysis`는 `SELECT public.<함수명>(…)`으로 호출한다. 이 RPC들은 Android의 `ExperimentApi`에 포함하지 않는다. 접속 방식: [Supabase Postgres 연결](https://supabase.com/docs/guides/database/connecting-to-postgres).

1. 필수 시각·로컬 집 위치 설정 뒤 참여자를 등록한다. 중복 ID 오류(`409`/`23505`)에는 다른 ID를 입력하도록 안내한다. 성공 후 `start_measurement`를 호출하고 반환된 서버 시작 시각을 저장한다. 재호출해도 시각은 바뀌지 않는다. 등록 뒤 설정에서 바꾼 시각은 동기화할 때마다 로컬 값으로 `updateSchedule`을 보내 서버에 반영한다([SyncEngine.kt](../app/src/main/java/com/example/posturetosleep/data/sync/SyncEngine.kt)). 분석 워커는 서버 시각으로 밤을 나누므로 앱의 저장 구간과 같아야 한다.
2. 샘플은 `sensor_samples`에, 이벤트는 `intervention_events`에 insert한다. `SensorSampleUpload.gravity`의 세 값을 DB의 `gravity_x/y/z`에 펼쳐 보내고 서버가 부여하는 `received_at`은 보내지 않는다. 서버에서 확인된 UUID만 로컬 전송 완료로 표시한다.
3. 적재 요청은 `Prefer: resolution=ignore-duplicates, return=representation`으로 보낸다. 서버에 이미 있는 UUID는 오류 없이 건너뛰고, 응답에는 새로 적재된 행만 돌아온다. 응답에 없는 UUID만 `findSamples`/`findEvents`로 한 번에 조회해 `received_at`을 제외한 전송 필드를 비교한다. 같으면 완료 처리하고 다르면 충돌로 기록해 원본을 보존한다. `occurred_at`은 서버가 UTC로 바꿔 돌려주므로 시각 값으로, `payload`는 JSON 객체로 비교한다. 4xx·5xx·네트워크 오류는 배치 전체가 적재되지 않은 것이므로 원래 UUID로 다시 보낸다. 요청·응답 예시는 7.3절에 있다.
4. 단계 조회 성공 시 로컬 캐시를 갱신한다. 실패·오프라인에는 캐시가 `INTERVENING`일 때만 개입한다. 후보 선택은 `select_posture_candidate`가 참여자 소유를 검증하며, 성공 응답 뒤에만 앱 선택 상태를 바꾼다.

API 경로·오류 코드의 근거: [Supabase Data REST API](https://supabase.com/docs/guides/api), [PostgREST RPC](https://docs.postgrest.org/en/stable/references/api/functions.html), [Supabase 오류 코드](https://supabase.com/docs/guides/api/rest/postgrest-error-codes), [Supabase API 보안](https://supabase.com/docs/guides/api/securing-your-api).

### 7.3 적재 요청·응답 예시

아래 응답은 로컬 Supabase 스택(PostgREST v16.6)에 publishable key로 실제 요청해 얻었다. 이벤트(`POST /intervention_events`)도 키 이름만 다르고 같은 규칙을 따른다.

**요청.** 배치는 최대 100개이며, 모든 객체가 같은 키를 가져야 한다. 값이 없는 필드도 키를 빼지 않고 `null`로 보낸다.

```http
POST /rest/v1/sensor_samples
apikey: <publishable key>
Content-Type: application/json
Prefer: resolution=ignore-duplicates, return=representation

[
  {"sample_id": "00000000-0000-4000-8000-00000000000a", "participant_id": "p1", "session_id": null,
   "occurred_at": "2026-11-28T01:00:00+09:00", "gravity_x": 0.1, "gravity_y": 0.2, "gravity_z": 9.8,
   "illuminance_lux": null, "collection_phase": "MEASURING", "bed_state": "IN_BED", "schema_version": 1},
  …
]
```

**성공.** `201`. 본문은 새로 적재된 행의 배열이며, 각 행에 서버가 부여한 `received_at`이 포함된다. `occurred_at`은 UTC로 돌아온다.

```json
201
[{"sample_id": "00000000-0000-4000-8000-00000000000e", "participant_id": "p1", "session_id": null,
  "occurred_at": "2026-11-27T16:00:00+00:00", "received_at": "2026-11-28T14:03:14.765595+00:00",
  "gravity_x": 0.1, "gravity_y": 0.2, "gravity_z": 9.8, "illuminance_lux": 3.5,
  "collection_phase": "MEASURING", "schema_version": 1, "bed_state": "IN_BED"}]
```

**중복·충돌.** 이미 있는 UUID가 섞여도 `201`이며, 그 행은 응답에서 빠진다. 중복 50개와 신규 50개를 보내면 신규 50개만 돌아온다. 내용이 같은 중복(멱등)과 내용이 다른 중복(충돌)은 응답으로 구분되지 않으므로, 빠진 UUID를 조회해 비교한다. 기존 행과 `received_at`은 바뀌지 않는다.

```http
GET /rest/v1/sensor_samples?sample_id=in.(00000000-0000-4000-8000-00000000000a,00000000-0000-4000-8000-00000000000b)
apikey: <publishable key>
```

```json
200
[{"sample_id": "00000000-0000-4000-8000-00000000000a", …, "received_at": "2026-11-28T14:03:14.72567+00:00"},
 {"sample_id": "00000000-0000-4000-8000-00000000000b", …, "received_at": "2026-11-28T14:03:14.72567+00:00"}]
```

**오류 응답.** 상태 코드와 `code` 값은 [Supabase 오류 코드](https://supabase.com/docs/guides/api/rest/postgrest-error-codes)를 참고한다.

## 8. 개인정보와 접근 경계

- 집 좌표·실제 GPS 위치·집 안/밖 상태·지오펜스 출입 이력은 서버 요청 본문·이벤트 payload·진단 로그에서 제외한다.
- 별도 이메일·비밀번호 인증은 구현하지 않는다. 앱은 등록된 `participant_id`를 조회·수정 대상으로 삼지만 ID 필터나 후보 소유권 확인만으로 요청자 신원을 증명하지 못한다. MVP에는 RLS를 적용하지 않는다.
- Android에는 secret/service_role 등 관리자 권한 키를 포함하지 않는다. 연구 데이터의 노출 범위와 수집 최소화는 실제 실험 전에 확인한다.
- 서버 데이터 삭제와 동의 철회는 참여자 ID만으로 즉시 실행하지 않고 연구자가 참여자를 확인한 뒤 수동 처리한다.
