# 개발 인터페이스 계약 (v1)

기준: [요구사항](requirements.md), [아키텍처](architecture.md), [데이터 계약](data-contract.md), [역할 분배](roles.md). **상태: 확정.** 타입·필드·함수 시그니처는 코드와 SQL을 기준으로 하며, 이 문서는 개발자 간 호출 순서와 오류 처리 규칙을 설명한다. 구현과 실기기 검증은 진행 중이다.

## 1. 소유권과 공통 규칙

| 경계 | 제공자 | 사용자 | 소유권 |
| --- | --- | --- | --- |
| Android 상태·명령 | A | B | A: 트리거·세션·로컬 기록, B: 화면 효과·자세 유지 시간 |
| 데이터 적재·조회 | C | A/B | C: DB 스키마·RPC·접근 정책, A: 업로드·단계 조회, B: 후보 조회·선택 UI |
| 침대 분류 모델 | C | A | C: 모델·전처리·버전, A: 최근 10개 원시 샘플 전달·`UNKNOWN` 처리 |

- 전송 금지 데이터와 발생·수신 시각, 재전송 식별자 규칙은 [데이터 계약](data-contract.md#1-데이터-범위와-저장-위치)을 따른다.
- 실제 호스트와 키는 환경별로 주입한다. Android에는 **publishable key만** 포함하고 secret/service key를 포함하지 않는다.
- 이 설계에는 사용자 인증이 없다. `participant_id` 필터와 후보 소유권 검사는 요청자가 본인임을 증명하지 못한다. C는 실험 데이터의 노출 범위와 Data API 권한을 실험 시작 전에 검토해야 한다.

## 2. A ↔ B: Android 내부 계약

타입과 함수 시그니처는 [AppContract.kt](../app/src/main/java/com/example/posturetosleep/core/AppContract.kt), 모델 호출 계약은 [BedClassifier.kt](../app/src/main/java/com/example/posturetosleep/core/BedClassifier.kt)를 기준으로 한다. B는 `AppState`를 읽고 변경을 `AppCommand`로 요청하며, A의 상태 객체를 직접 수정하지 않는다.

- `CONFIRMATION`에서 B가 수락 명령을 보내면 A는 새 세션 ID를 만들고 `SESSION_STARTED`, 수락 응답, `INTERVENTION_STARTED`를 로컬에 기록한 뒤 `ACTIVE`를 발행한다. 거절하면 세션 없이 응답을 기록하고 10분 뒤 트리거를 다시 평가한다.
- 일시정지 시 A는 수집·화면 꺼짐 타이머를, B는 화면 효과·자세 유지 타이머를 멈춘다. 재개 시 같은 세션 ID를 유지하고 각 타이머와 가림 진행률을 0으로 초기화한다. 일시정지 중 화면 꺼짐은 세션을 종료하지 않는다.
- 당일 취소 시 A는 취소와 세션 종료 이벤트를 기록하고 그날의 수집·개입을 멈춘다. B는 화면 효과를 해제한다. 화면 꺼짐 30분 종료 판정은 `ACTIVE`에서만 한다.
- 명령은 현재 상태에서 허용될 때만 적용한다. 후보 선택을 서버에 저장한 뒤 B가 A에게 선택 명령을 보내면 A가 선택 상태와 `POSTURE_SELECTED`를 기록한다.
- A는 최근 10초의 원시 중력 벡터 10개를 C의 모델 어댑터에 전달한다. 입력 부족·센서 오류·추론 오류는 앱에서 `UNKNOWN`으로 처리한다. C는 모델 파일·버전·입력 텐서 형식·내부 전처리 규격을 제공한다.

## 3. Android ↔ Supabase: 공통 HTTP 계약

앱의 함수·DTO는 [ExperimentApi.kt](../app/src/main/java/com/example/posturetosleep/data/ExperimentApi.kt), DB 테이블·RPC 시그니처는 [SQL 마이그레이션](../supabase/migrations/)을 기준으로 한다. 아래는 이 두 파일에 없는 호출 순서와 오류 처리 규칙이다. 기본 경로는 `https://<project-ref>.supabase.co/rest/v1`이며 Android에는 publishable key만 포함한다.

### 3.1 등록과 측정 시작

ID·필수 시각·로컬 집 위치 설정을 마친 뒤 `POST /participants`로 등록한다. 집 좌표는 전송하지 않는다. ID 중복 오류(`409`/`23505`)에는 다른 ID 입력을 안내한다. 등록 성공 후 `POST /rpc/start_measurement`를 호출하고 반환된 서버 시작 시각을 로컬에 저장한다. 재호출해도 시작 시각은 바뀌지 않는다.

### 3.2 샘플과 이벤트 적재

샘플은 요청당 최대 100개를 `POST /sensor_samples`로 insert한다. `SensorSampleUpload.gravity`의 세 값을 DB의 `gravity_x/y/z`에 펼쳐 보내며 `received_at`은 보내지 않는다. 서버에서 확인된 UUID만 로컬 전송 완료로 표시한다. 중력 센서 미지원 시 샘플 대신 `SENSOR_UNAVAILABLE` 이벤트를 기록한다.

이벤트는 `POST /intervention_events`로 insert한다. 측정 기간의 모든 선행 샘플 업로드가 확인된 뒤에만 `MEASUREMENT_UPLOAD_COMPLETED`를 보낸다. 화면 켜짐·꺼짐은 샘플 필드가 아닌 상태 변경 이벤트다. 이벤트 종류와 기록 규칙은 [데이터 계약 5절](data-contract.md#5-이벤트-카탈로그)을 따른다.

### 3.3 중복·충돌·전송 오류

중복 ID 오류(`409`/`23505`)가 발생하면 해당 UUID의 서버 행을 조회해 `received_at`을 제외한 전송 필드를 비교한다. 같으면 완료 처리하고, 다르면 충돌로 기록해 로컬 원본을 보존한다. 같은 배치의 다른 UUID는 성공이 확인될 때까지 대기시킨 뒤 재전송한다. 네트워크·서버 오류에도 원래 UUID를 유지한다.

### 3.4 실험 단계와 자세 후보

단계 조회가 성공하면 로컬 캐시를 갱신한다. 실패·오프라인에는 캐시가 `INTERVENING`일 때만 개입을 허용한다. 후보 조회는 빈도·마지막 관측일 내림차순, 후보 ID 오름차순으로 정렬하고, 선택값이 없으면 첫 후보를 보여준다. 후보가 0개이면 개입하지 않는다.

후보 선택은 `POST /rpc/select_posture_candidate`가 해당 참여자의 후보인지 검증한다. 성공 응답 뒤에만 B가 A에게 선택 명령을 보내고, 다른 참여자의 후보나 존재하지 않는 후보는 선택 상태를 바꾸지 않는다.

### 3.5 분석 완료

워커는 업로드 완료 이벤트가 확인된 참여자를 분석한다. 후보가 1개 이상이면 워커 전용 `complete_analysis` 호출로 후보 저장과 단계 전환을 함께 완료한다. 실패·후보 0개 처리와 최대 3회 재시도는 [아키텍처의 상태 전이](architecture.md#51-실험-단계-supabase-저장-analysisworker-변경)를 따른다.

## 4. 구현·검증 항목

- [ ] C: SQL 마이그레이션의 클라이언트 RPC 응답·권한과 중복 조회 경로를 검증
- [ ] A/C: 100건 배치 부분 실패 시 대기 UUID와 재전송 동작을 통합 테스트로 확인
- [ ] C/A: BedClassifier 텐서 형식, 내부 전처리 계산, 버전, Android 추론 결과 예시 인계
- [ ] 실기기: 지오펜스 초기 진입·권한 철회, 백그라운드 수집, 화면 효과 범위 검증

API 경로와 오류 코드의 기술적 근거: [Supabase Data REST API](https://supabase.com/docs/guides/api), [PostgREST RPC](https://docs.postgrest.org/en/stable/references/api/functions.html), [Supabase 오류 코드](https://supabase.com/docs/guides/api/rest/postgrest-error-codes), [Supabase API 보안](https://supabase.com/docs/guides/api/securing-your-api).
