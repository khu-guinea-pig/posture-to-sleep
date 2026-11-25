# 데이터 계약

> 원문: [Notion 데이터 계약](https://app.notion.com/p/4211ce939b958108bed0d17bb5e64ded) · 가져온 시각: 2026-11-25T09:30:32.838Z

> 이 문서는 [요구사항](requirements.md)과 [아키텍처](architecture.md)를 기준으로 한 데이터 계약이다. 실험 목적에 필요한 데이터 신뢰성·개입 검증·개인정보 보호를 우선한다.

## 1. 데이터 범위와 저장 위치

| 데이터 종류 | 목적 | 저장 위치 | 생성·변경 주체 |
| --- | --- | --- | --- |
| 참여자 ID·실험 설정 | 참여자 연결, 목표 취침 시각 관리 | Android / Supabase | Android |
| 집 중심 좌표·지오펜스 반경 | 집 안 여부 판정 | **Android 로컬 전용** | Android |
| 지오펜스 상태(isAtHome) | 취침 트리거 조건 평가 | **Android 로컬 전용** | GeofencingClient 연동 |
| 자세·조도 센서 샘플 | 5일 자세 측정, 군집화, 실험 분석 | Android 로컬 → Supabase | Android |
| 세션·개입 이벤트 | 개입 발생 및 변화 재구성 | Android 로컬 → Supabase | Android |
| 업로드 오류·진단 기록 | 누락과 재시도 확인 | Android 로컬 / 필요한 비위치 진단 정보만 전송 | Android |
| 실험 단계·분석 상태 | 측정·분석·개입 단계 관리 | Supabase | Raspberry Pi AnalysisWorker |
| 자세 후보·대표 중력 벡터 | 목표 자세 선택과 개입 | Supabase → Android | AnalysisWorker |
| 사용자가 선택한 목표 자세 | 이후 개입 기준 | Android / Supabase(participants.selected\_candidate\_id) | Android |
| 침대 안/밖 판정 모델 | 로컬 트리거 판정 | **Android 앱에 내장** | Python에서 학습 후 앱 빌드에 포함 |

**전송 경계**

- 집 좌표(위도·경도), 실제 GPS 좌표, 위치를 직접 식별할 수 있는 값은 Supabase에 전송하지 않는다. 설정 데이터와 로그에도 포함하지 않는다.
- Android의 GeofencingClient는 반경 100m(조정 가능)에서 ENTER/EXIT 이벤트로 집 안/밖 상태를 갱신한다. 초기 진입 판정도 로컬에서 처리한다.
- isAtHome은 로컬 트리거 판정용이다. 서버 샘플·이벤트 계약에 위치 좌표나 지오펜스 출입 이력을 넣지 않는다.
- 침대 안/밖 판정 모델은 앱에 내장하므로 모델 다운로드 API나 모델 결과 수신 테이블을 두지 않는다. 다만 자세 군집화 결과인 개인별 자세 후보는 Supabase에서 조회한다.

## 2. 식별자와 시간의 의미

- 참여자 ID는 사용자가 정하고 서버에서 중복 등록을 막는다. 샘플·이벤트의 UUID는 재전송에도 유지한다.
- 세션 ID는 개입 수락 시 생성한다. 수락 전 트리거·알림·거절 사건과 일반 측정 샘플에는 세션 ID가 없다.
- Android가 생성한 샘플·이벤트의 발생 시각은 기기 시각을 그대로 기록하고, 수신 시각은 서버가 최초 적재할 때 부여한다. 재전송으로 수신 시각을 바꾸지 않는다. 기기 시계 오차는 분석 단계에서 확인한다.
- 자세 유지·화면 꺼짐의 지속 시간은 Android 단조 증가 시계로 판정한다. 재부팅하면 진행 중인 판정을 초기화하고 중단 구간을 기록한다.
- 서버 단계 조회에 실패하면 마지막 로컬 단계가 `INTERVENING`일 때만 개입을 허용한다. 캐시가 없거나 다른 단계이면 개입하지 않는다.

## 3. 데이터 불변식

테이블·컬럼·타입·제약 조건의 기준은 [SQL 마이그레이션](../supabase/migrations/)이다. 아래 규칙은 저장 주체와 시점이 달라도 유지해야 하는 데이터 계약이다. SQL이 강제하지 않는 규칙은 Android 또는 워커가 보장한다.

### 3.1 참여자와 실험 시작

- 필수 취침·기상 시각과 로컬 집 위치를 설정한 뒤 ID와 두 시각을 서버에 등록한다. 사용자 지정 ID는 이메일·비밀번호 없이 사용하며 중복 등록을 막는다.
- 실험 시작 시 서버 시각으로 측정 시작 시각을 한 번 기록한다. 5일 측정은 이 시각부터 계산하고, 재시작·설정 수정으로 바꾸지 않는다. 시각 설정을 수정하면 이후 트리거에 반영하며 자정 넘김을 지원한다.
- 분석 이후의 실험 단계는 워커가 변경한다. 1주 개입이 끝나면 참여자가 앱 사용을 종료하는 것으로 운영하며, 별도 완료 단계나 자동 종료는 두지 않는다.

### 3.2 센서 샘플과 침대 판정

- 측정·개입 기간에 중력 벡터를 1초 간격의 기기 축 원시 값(m/s²)으로 수집한다. 중력 센서가 없거나 읽기에 실패하면 자세 샘플을 만들지 않고 `SENSOR_UNAVAILABLE`을 기록하며 침대 판정은 `UNKNOWN`이다. 조도 결측은 NULL로 저장하고 조도 트리거는 미충족으로 처리한다.
- 화면 켜짐·꺼짐은 샘플에 넣지 않고 상태 변경 이벤트로 기록한다. 집 좌표·GPS 좌표·집 안 상태는 서버 샘플에 넣지 않는다.
- [BedClassifier](../app/src/main/java/com/example/posturetosleep/core/BedClassifier.kt)는 최근 10초의 원시 중력 벡터 10개를 시간순으로 받는다. 모델의 정상 판정은 `IN_BED`/`OUT_OF_BED`이며, 입력 부족·센서 오류·추론 오류는 앱에서 `UNKNOWN`으로 처리한다. 모델 내부 전처리 규격은 학습 담당자가 전달한다. 조도·지오펜스·시각은 모델 밖에서 평가한다.

### 3.3 자세 후보와 선택

- 후보는 5일 측정 중 관측한 스마트폰 사용 자세의 군집 결과다. 실제 입면 순간의 자세로 단정하지 않는다.
- 사용자가 선택한 후보는 해당 참여자 소유여야 한다. 선택 저장은 DB 함수가 검증하고, 앱은 저장 성공 후 선택 상태를 확정한다. 후보 ID는 다른 자세에 재사용하지 않는다.
- 명시적으로 선택하지 않으면 [요구사항 US-08](requirements.md#us-08-목표-자세-후보-조회-및-선택)의 기본 후보를 사용한다. 후보가 0개이면 분석 실패로 처리하고 남은 시도가 있을 때만 재시도한다. 기본 자세로 대체하지 않는다.

### 3.4 세션과 개입 이벤트

- 트리거와 알림은 세션 이전의 사건이다. 수락 시 세션을 만들고 세션 시작·응답·개입 시작을 각각 기록한다. 거절 시 세션을 만들지 않고 10분 뒤 조건을 재평가한다.
- Active에서 화면 꺼짐이 연속 30분 지속되면 세션을 종료한다. Paused에서는 센서 수집·화면 개입·자세 유지 30초·화면 꺼짐 30분 타이머를 중단하고, 재개 시 기존 세션 ID로 지속 시간과 가림 진행률을 0부터 다시 측정한다. 당일 취소는 취소와 세션 종료를 모두 기록하고 그날의 수집·개입을 끝낸다.
- MVP는 별도 세션 테이블 없이 이벤트의 세션 ID로 구간을 복원한다. 이벤트별 의미는 5절을 따른다.

### 3.5 분석 시도 이력

- 워커는 분석 시도마다 진단 이력을 기록한다. 재시도 번호는 최초 0, 재시도 1·2이다. 실패 원인과 재시도 횟수를 서버에서 확인할 수 있어야 한다.
- 참여자 행의 재시도 횟수는 성공 시 0으로 초기화한다. 전체 이력은 분석 시도 테이블에 남긴다.

## 4. 분석 적재 경계

실험 단계 전이와 최대 3회 재시도·비정상 종료 복구는 [아키텍처의 상태 전이](architecture.md#51-실험-단계-supabase-저장-analysisworker-변경)를 따른다.

- Android는 5일 측정이 끝나면 완료 이벤트를 로컬에 만들고, 해당 기간의 모든 선행 샘플 업로드가 성공한 뒤 서버에 보낸다. 워커는 이 이벤트를 확인한 참여자만 분석한다.
- 워커는 실제 분석 전에 시도를 기록한다. 후보가 1개 이상이면 [SQL 마이그레이션](../supabase/migrations/)의 `complete_analysis`로 후보 저장과 `INTERVENING` 전환을 한 트랜잭션에서 완료한다. 성공 후 자동 재분석과 후보 교체는 하지 않는다.

## 5. 이벤트 카탈로그

공통 컬럼의 타입은 [SQL 마이그레이션](../supabase/migrations/)을 따른다. 아래 표는 `schema_version = 1`의 `payload` 계약이다. 표의 키는 필수이며, 표시하지 않은 키는 넣지 않는다. `{}`는 빈 JSON 객체다. UUID는 UUID 형식 문자열, 시각은 시간대 오프셋을 포함한 ISO 8601 문자열, 정수는 JSON 정수다. `session_id`·`occurred_at` 등 공통 컬럼은 `payload`에 복제하지 않는다.

| event\_type | 발생 시점 | 필수 `payload` | 공통 컬럼·판정 규칙 |
| --- | --- | --- | --- |
| SESSION\_STARTED | 참여자가 개입을 수락한 시점 | `{}` | 새 `session_id`를 설정하고 수락 시각을 `occurred_at`에 기록 |
| CONFIRMATION\_SHOWN | 개입 시작 여부 알림 표시 | `{}` | `session_id = NULL`; 표시 시각은 `occurred_at` |
| CONFIRMATION\_RESPONDED | 시작 수락·거절 | `response`: `ACCEPT` / `DECLINE` | 거절 시 `session_id = NULL`, 수락 시 생성된 `session_id` |
| INTERVENTION\_STARTED | 참여자가 수락하여 개입 시작 | `target_candidate_id`: UUID | 수락으로 시작한 세션에 기록 |
| TARGET\_POSTURE\_HELD | 목표 자세를 30초 유지 | `held_duration_ms`: 30000 이상 정수 | 자세 유지 판정 시각을 `occurred_at`에 기록 |
| INTERVENTION\_STAGE\_CHANGED | 개입 단계 변화 | `from_stage`, `to_stage`: `GUIDING` / `OBSCURING` | `GUIDING` → `OBSCURING`이 화면 가림 시작을 나타냄 |
| INTERVENTION\_PAUSED | 참여자가 일시정지 | `{}` | 수집·화면 효과·30초·30분 타이머 중단 |
| INTERVENTION\_RESUMED | 일시정지 해제 | `{}` | 같은 세션에서 재평가하고 타이머·가림 진행률 초기화 |
| INTERVENTION\_CANCELLED\_TODAY | 당일 개입·센서 수집 취소 | `{}` | 같은 세션에 `SESSION_ENDED`도 기록 |
| SESSION\_ENDED | 화면 꺼짐 30분 지속 또는 당일 취소 | `end_reason`: `SCREEN_OFF_30_MIN` / `CANCELLED_TODAY` | 종료 시각은 `occurred_at` |
| POSTURE\_SELECTED | 참여자가 자세 후보 선택 | `candidate_id`: UUID | 서버에 선택 저장 성공 후 기록 |
| SENSOR\_UNAVAILABLE | 중력 센서 미지원·읽기 실패·권한 철회 | `sensor_type`: `GRAVITY`; `reason`: `UNSUPPORTED` / `READ_ERROR` / `PERMISSION_REVOKED` | 자세 샘플은 만들지 않음 |
| MEASUREMENT\_UPLOAD\_COMPLETED | 5일 측정 샘플 업로드가 모두 성공한 시점 | `measurement_started_at`, `measurement_ended_at`: 시각 | 워커 분석 시작 조건 |
| SCREEN\_TURNED\_ON | 스마트폰 화면이 켜질 때 | `{}` | 변경 시각은 `occurred_at` |
| SCREEN\_TURNED\_OFF | 스마트폰 화면이 꺼질 때 | `{}` | 변경 시각은 `occurred_at` |
| TIMING\_INTERRUPTED | 재부팅으로 지속 시간 판정 초기화 | `reason`: `DEVICE_REBOOT`; `interrupted_timer_type`: `POSTURE_HOLD` / `SCREEN_OFF` | 중단 시각은 `occurred_at` |
| UPLOAD\_FAILED | 전송 실패 | `error_code`: 문자열; `retry_count`: 0 이상 정수 | 위치 정보·자유 입력은 기록하지 않음 |
| EXPERIMENT\_PHASE\_CHANGED | 워커가 단계 변경 | `from_phase`, `to_phase`: SQL의 `experiment_phase` 값 | 세션과 무관하므로 `session_id = NULL` |
| ANALYSIS\_FAILED | 워커 분석 실패 | `error_code`: 문자열; `retry_number`: 0~2 정수 | 세션과 무관하므로 `session_id = NULL` |

- 개입 시작 거절 시 세션을 생성하지 않고 거절 사건을 기록한다. 10분 뒤 조건을 다시 평가하며, 나중에 수락하면 그때 새 세션을 생성한다. 개입 전환·거절 등의 사건을 구분하여 실험 흐름을 복원할 수 있어야 한다.
- 위치 정보 유출을 피하기 위해 서버 이벤트에 개별 위치 판정값이나 지오펜스 ENTER/EXIT 시각을 기록하지 않는다. 알림 표시와 개입 시작 사건으로 실험 흐름을 확인한다.
- 샘플과 이벤트에 불필요한 디버그 메시지나 사용자 자유 입력을 포함하지 않는다.

## 6. 로컬 저장·동기화 계약

1. Android가 생성한 센서 샘플과 이벤트는 로컬에 먼저 기록한다. 집 좌표와 지오펜스 설정은 별도 로컬 설정으로 보관한다.
2. 네트워크가 가능하면 위치 정보를 제외한 전송 대상 레코드만 Supabase에 일괄 업로드한다. 1회 전송 배치는 최대 100개 레코드로 구성한다. 하루 1회 이상 업로드를 시도하며, 연결 복구 시 미전송 데이터를 재시도한다. 고정 실행 시각은 정하지 않는다.
3. 실패한 레코드는 원래 sample\_id/event\_id를 유지한 채 재시도한다. 성공 여부를 확인하기 전에는 삭제하지 않는다.
4. 서버는 sample\_id/event\_id에 고유성 제약을 적용해 중복 적재를 방지한다. 이미 적재된 동일 ID·동일 내용의 레코드를 다시 전송한 경우에는 기존 데이터를 유지하고 업로드 성공으로 처리하는 멱등성 방식을 사용한다. 동일 ID에 다른 내용이 들어오면 성공으로 간주하지 않고 충돌을 기록한다.
5. 업로드 실패는 원인·횟수를 기록한다. 업로드 실패 때문에 센서 샘플이나 개입 이벤트가 사라져서는 안 된다.

- 샘플·이벤트 적재에는 Supabase Data API의 테이블 insert를 사용하며, 기존 행을 덮어쓰는 upsert는 사용하지 않는다. 중복 ID로 배치가 실패하면 서버 행을 조회해 received\_at을 제외한 전송 필드를 비교한다. 동일한 행은 완료 처리하고 내용이 다른 행은 충돌로 기록해 원본을 보존한 뒤, 나머지 미전송 건을 재시도한다.

**저장·동기화 방식**

- Supabase PostgreSQL 테이블을 기본 적재 경로로 사용한다. 별도 Storage 파일 파이프라인이나 메시지 큐는 사용하지 않는다.
- Android 로컬 저장에는 아키텍처의 LocalRepository와 Room을 사용한다.
- 일반적인 배터리·성능 최적화보다 데이터 누락을 발견하고 개입 사건을 재구성할 수 있는 기록을 우선한다.

## 7. 개인정보 정책

- 위치 좌표는 Android 로컬 전용이며, 서버 요청 본문·이벤트 payload·진단 로그에서 제외한다.
- 참여자별 별도 이메일·비밀번호 인증은 실험용 MVP에서 구현하지 않는다.
- Android는 등록된 participant\_id를 사용해 해당 ID의 데이터만 조회·수정 대상으로 삼는다. ID만으로 요청자의 신원을 확인할 수는 없으므로 이를 본인 인증 또는 비공개 접근 보장으로 표현하지 않는다.
- 다만 접근 제한이 없더라도 관리자 권한 키(service\_role 등)를 Android에 포함해서는 안 된다.
- 동의 철회 및 서버 데이터 삭제는 참여자 ID만으로 요청을 즉시 실행하지 않고, 연구자가 참여자를 확인한 후 수동으로 처리한다.

## 8. 참조

- [요구사항](https://app.notion.com/p/4211ce939b9581ee8ab3ec27820f468e)
- [아키텍처 ](https://app.notion.com/p/4211ce939b9581e48115d632e7525487)
- [역할분배](https://app.notion.com/p/4211ce939b9580d98ab7d42b20892c2f)
