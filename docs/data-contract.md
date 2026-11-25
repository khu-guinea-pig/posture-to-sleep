# 데이터 계약

> 원문: [Notion 데이터 계약](https://app.notion.com/p/4211ce939b958108bed0d17bb5e64ded) · 가져온 시각: 2026-11-25T09:30:32.838Z

> 이 문서는 [요구사항](https://app.notion.com/p/4211ce939b9581ee8ab3ec27820f468e)과 [아키텍처 ](https://app.notion.com/p/4211ce939b9581e48115d632e7525487)를 기준으로 작성한 데이터 계약 초안이다. **확정**은 두 문서에서 결정한 정책이며, **제안**과 **미결정**은 구현 전에 확인해야 한다. 실험 목적에 필요한 데이터 신뢰성·개입 검증·개인정보 보호를 우선한다.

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

**확정된 전송 경계**

- 집 좌표(위도·경도), 실제 GPS 좌표, 위치를 직접 식별할 수 있는 값은 Supabase에 전송하지 않는다. 설정 데이터와 로그에도 포함하지 않는다.
- Android의 GeofencingClient는 반경 100m(조정 가능)에서 ENTER/EXIT 이벤트로 집 안/밖 상태를 갱신한다. 초기 진입 판정도 로컬에서 처리한다.
- isAtHome은 로컬 트리거 판정용이다. 서버 샘플·이벤트 계약에 위치 좌표나 지오펜스 출입 이력을 넣지 않는다.
- 침대 안/밖 판정 모델은 앱에 내장하므로 모델 다운로드 API나 모델 결과 수신 테이블을 두지 않는다. 다만 자세 군집화 결과인 개인별 자세 후보는 Supabase에서 조회한다.

## 2. 공통 식별자와 시간 계약

| 필드 | 적용 대상 | 의미 및 규칙 |
| --- | --- | --- |
| participant\_id | 참여자·샘플·이벤트·분석 결과 | 사용자가 직접 지정하는 고유 ID. Supabase에서 중복 등록을 차단 |
| session\_id | 세션 관련 이벤트·샘플 | 참여자가 개입을 수락한 시점에 생성하는 UUID. 수락 이전의 트리거·알림·거절 이벤트와 일반 측정 샘플은 NULL 허용(확정) |
| sample\_id / event\_id | 센서 샘플 / 이벤트 | UUID 고유 식별자. 재전송 시에도 동일 값을 유지(확정) |
| occurred\_at | 센서 샘플·이벤트 | 발생 시각. 서버에는 TIMESTAMPTZ/UTC로 저장(확정) |
| received\_at | 서버 적재 데이터 | Supabase 서버가 최초 수신한 시각. TIMESTAMPTZ, 서버 기본값 now(); Android 전송 본문에는 포함하지 않고 멱등 재전송 시 변경하지 않음 |
| schema\_version | 원격 샘플·이벤트 | 데이터 포맷 버전(확정) |
| elapsed\_ms | 로컬 상태 판정 | 자세 30초 유지, 화면 꺼짐 30분 등 경과 시간 판정용. Android 단조 증가 시계 사용(확정) |

- **확정:** 인터넷 연결이 없더라도 발생 시점과 고유 ID를 유지한 채 로컬에 보존하고, 연결 복구 후 업로드한다.
- **확정:** 서버 단계 조회에 실패해도 로컬에 마지막으로 저장된 단계가 INTERVENING이면 개입을 허용한다. 로컬 단계가 없거나 ANALYZING·FAILED이면 개입하지 않는다. 서버 조회 성공 시 캐시를 갱신한다.
- **확정:** 서버 시각은 TIMESTAMPTZ/UTC로 통일하고, 사용자에게 표시할 때 기기 시간대를 적용한다. 샘플·이벤트 ID에는 UUID를 사용한다.
- **확정:** 기기 시계 오차는 자동 보정하지 않는다. 발생 시각은 기기 시각 그대로 기록하고, 분석 단계에서 비정상 시각·역순 타임스탬프를 확인한다.
- **확정:** 재부팅으로 단조 증가 시계가 초기화되면 진행 중인 자세 유지·화면 꺼짐 지속 시간 판정을 초기화한다. 재부팅 전후의 경과 시간을 이어서 계산하지 않고 해당 측정 구간을 중단으로 기록한다.
- **확정:** 취침 트리거와 알림 표시만으로는 세션을 만들지 않는다. 사용자가 개입 시작을 수락할 때 session\_id를 생성한다. 거절 이벤트는 session\_id 없이 기록하고 10분 뒤 트리거를 재평가한다.

## 3. 데이터 엔터티 계약

아래 엔터티 구조는 **구현 초안**이다. 공통 컬럼의 PostgreSQL 타입과 인덱스·버전 관리 원칙은 8.1절에서 확정했다. 구체적인 CREATE TABLE 및 제약 조건은 구현 시 작성한다.

### 3.1 participants — 참여자와 실험 상태

| 필드(제안) | 타입 예시 | 의미 |
| --- | --- | --- |
| participant\_id | text, PK | 사용자 지정 ID; DB UNIQUE 제약 |
| target\_bedtime | time | 목표 취침 시각 |
| wake\_time | time, NOT NULL | 사용자가 필수 입력하는 기상 시각. 목표 취침 30분 전부터 다음 날 기상 시각까지의 트리거 허용 구간에 사용 |
| measurement\_started\_at | timestamptz | 5일 측정 기간 기준 시각 |
| experiment\_phase | enum/text | MEASURING, ANALYZING, FAILED, INTERVENING |
| phase\_updated\_at | timestamptz | 최근 단계 변경 시각 |
| analysis\_retry\_count | integer | 최초 분석을 제외한 재시도 횟수(0\~2). 최초 시도를 포함한 총 분석 횟수는 1 + 재시도 횟수 |
| analysis\_last\_error | text, nullable | 최근 분석 오류의 분류 코드; 민감한 원문·위치정보 제외 |
| analysis\_last\_attempt\_at | timestamptz, nullable | 워커의 최근 분석 시각 |
| selected\_candidate\_id | uuid, nullable, FK → posture\_candidates.candidate\_id | 참여자가 명시적으로 선택한 목표 자세 ID. 미선택 NULL이면 빈도·최근 등장 순으로 기본 후보 결정. 선택 후보가 해당 참여자 소유인지 검사 |

- **확정:** 사용자 지정 ID는 가입용 이메일·비밀번호 없이 등록한다. 동일한 ID로 동시에 등록하는 경우에도 중복 등록되지 않아야 한다.
- 온라인 ID 등록 성공 후 필수 취침·기상 시각과 로컬 집 위치 설정을 마쳐 실험을 시작할 때, 서버 시각으로 measurement\_started\_at을 한 번 기록한다. 5일 측정은 이 시각부터 계산하며 재시작·설정 수정으로 바꾸지 않는다.
- **확정:** 실험 단계의 변경은 Raspberry Pi의 Python 워커가 담당하고, Android는 Supabase에서 조회한다.
- **확정:** 목표 취침 시각과 기상 시각을 기본값 없이 필수 입력받는다. 설정 변경은 이후 트리거 평가에 반영하고, 자정을 넘기는 시간 구간을 지원한다.
- **확정:** 별도 COMPLETED 단계는 두지 않고, INTERVENING 이후에는 상태를 전이하지 않는다.
- **확정:** 실험 참여자는 1주 개입 후 앱을 더 사용하지 않는 것으로 운영한다. 기간 만료에 따른 자동 개입 중단 기능과 종료 시각 필드는 구현하지 않는다. experiment\_phase도 INTERVENING을 유지한다.

### 3.2 sensor\_samples — 자세 측정 샘플

| 필드(제안) | 형식·단위 | 용도 |
| --- | --- | --- |
| sample\_id | uuid, PK | 업로드 중복 방지 |
| participant\_id | text | 참여자 연결 |
| session\_id | uuid, nullable | 측정·개입 세션 연결 |
| occurred\_at | timestamptz | 센서 측정 시각 |
| received\_at | timestamptz, 서버 기본값 now() | 최초 서버 적재 시각. 재전송에도 변경하지 않음 |
| gravity\_x, gravity\_y, gravity\_z | float, 기기 X/Y/Z축의 원시 중력 벡터(m/s²) | 자세 군집화에 사용할 중력 벡터(정규화 없이 저장) |
| illuminance\_lux | float, nullable | 조도 측정값. 센서 미지원·유효하지 않은 값은 NULL 저장; 최근 10초 중앙값 판정은 앱에서 수행 |
| collection\_phase | enum/text | MEASURING / INTERVENING 등 수집 당시 실험 단계 |
| schema\_version | integer, 초기 1 | 샘플 형식 식별 |

- **확정:** 분석을 위한 자세 데이터는 5일 측정 기간에 수집하고, 매일 Supabase에 적재한다. 개입 기간에도 센서 데이터를 수집한다.
- **확정:** 집 좌표·GPS 좌표·isAtHome 원시 상태는 sensor\_samples에 포함하지 않는다.
- **확정:** 중력 센서 미지원·읽기 실패 시 자세 샘플을 생성하지 않고 SENSOR\_UNAVAILABLE 이벤트를 기록한다. 침대 분류 결과는 UNKNOWN이다. 조도 센서 결측 시 illuminance\_lux는 NULL로 저장하고 조도 트리거를 미충족으로 처리한다.
- **확정:** screen\_state 컬럼은 센서 샘플에 넣지 않고, 화면 켜짐·꺼짐은 변경 시마다 별도 이벤트로 저장한다.
- **확정:** 센서 샘플은 1초 간격으로 기록하고, 서버 업로드는 요청당 100개씩 묶는다. 중력 벡터는 Android 기기 축 기준 원시 m/s²로 저장하며 정규화하지 않는다. 조도가 없거나 유효하지 않으면 NULL, 화면 켜짐·꺼짐은 상태 변경 이벤트로 기록한다.
- **확정:** Android 앱 개발에서 학습용 정답 라벨 수집 방법·라벨 형식은 정의하지 않는다. 앱에 내장할 BedClassifier의 추론 입력·출력 계약만 지원한다.

### 3.2.1 BedClassifier — 앱 내장 분류 모델 입출력

| 구분 | 계약 | 설명 |
| --- | --- | --- |
| 입력 | 최근 10초의 중력 벡터 샘플 10개를 시간순으로 전달 | 각 샘플은 gravity\_x, gravity\_y, gravity\_z(float, m/s²). Android 기기 X/Y/Z축 기준, 1초 간격으로 수집한 원시 값 |
| 정상 출력 | IN\_BED / OUT\_OF\_BED | 현재 시점의 침대 안/밖 추정 결과 1개 |
| 미판정 출력 | UNKNOWN | 센서 결측, 모델 입력 부족, 추론 오류 시 Android의 BedClassifier에서 반환. 트리거의 침대 안 조건을 충족하지 않은 것으로 처리 |

- 모델은 Python에서 학습하고 Android 앱에 내장한다. 추론은 Android 로컬에서 수행하며, 학습용 정답 라벨은 이 입출력 계약에 포함하지 않는다.
- 조도, 지오펜스 상태, 목표 취침 시각은 모델 입력에 포함하지 않고 TriggerEvaluator에서 별도로 판정한다.
- **확정:** 분류 입력은 최근 10초의 중력 벡터 10개로 고정한다. Android는 정규화하지 않은 원시 값을 전달하며, 모델 고유의 전처리는 BedClassifier 내부에서 수행한다. 전처리 구현 규격은 학습 담당자가 Android 담당자에게 전달한다.

### 3.3 posture\_candidates — 분석된 자세 후보

| 필드(제안) | 타입 예시 | 의미 |
| --- | --- | --- |
| candidate\_id | uuid, PK | 자세 후보 식별 |
| participant\_id | text | 해당 참여자 |
| representative\_gravity\_x/y/z | float | 군집 대표 중력 벡터 |
| frequency | integer | 측정 기간 내 해당 자세 빈도 |
| last\_observed\_on | date/timestamptz | 해당 자세의 마지막 등장 일자 |
| analysis\_version | text | 군집화 결과 버전 |
| created\_at | timestamptz | 후보 저장 시각 |

- **확정:** 사용자가 선택하지 않으면 (빈도, 마지막 등장 일자) 내림차순 첫 번째 후보를 기본 목표 자세로 적용한다.
- 기본 후보 정렬의 동률은 candidate\_id 오름차순으로 결정한다. 선택 저장은 PostgreSQL 함수를 Supabase Data API로 호출하고, Android는 저장 성공 후 선택 상태를 확정한다.
- **확정:** 사용자가 선택한 candidate\_id는 participants.selected\_candidate\_id에 저장한다. 해당 참여자의 후보만 선택할 수 있으며 후보 ID는 다른 자세에 재사용하지 않는다. 미선택(NULL) 시 빈도·마지막 관측일 내림차순 첫 번째 후보를 사용한다.
- **확정:** 이 후보는 5일 측정 기간 중 관측된 스마트폰 사용 자세를 군집화한 결과다. 실제로 잠든 순간의 자세라고 단정하지 않는다.
- **확정:** 분석 성공은 자세 후보가 1개 이상 저장된 경우로 정의한다. 후보가 0개이면 분석 실패로 처리하여 FAILED로 전환한다. 남은 시도 횟수가 있을 때만 재시도하며 기본 자세로 대체하지 않는다.

### 3.4 intervention\_events — 세션 및 개입 사건

| 필드(제안) | 형식 | 의미 |
| --- | --- | --- |
| event\_id | uuid, PK | 동일 이벤트의 중복 적재 방지 |
| participant\_id | text | 참여자 연결 |
| session\_id | uuid, nullable | 관련 세션 |
| event\_type | enum/text | 아래 이벤트 카탈로그 참조 |
| occurred\_at | timestamptz | 실제 발생 시각 |
| received\_at | timestamptz, 서버 기본값 now() | 최초 서버 적재 시각. 재전송에도 변경하지 않음 |
| payload | jsonb | 이벤트별 최소 속성; GPS 좌표 제외 |
| schema\_version | integer, 초기 1 | 이벤트 구조 버전 |

- **확정:** 트리거 발생과 알림 표시는 세션 이전의 사건이다. 수락 시 session\_id를 생성해 SESSION\_STARTED를 기록하고, 확인 응답과 INTERVENTION\_STARTED는 별도 이벤트로 기록한다. 거절 시에는 세션을 만들지 않는다.
- **확정:** Active 중 화면 꺼짐이 연속 30분 지속되면 SESSION\_ENDED(end\_reason=SCREEN\_OFF\_30\_MIN)를 기록한다. Paused에서는 센서 수집·화면 개입·자세 유지 30초 타이머·화면 꺼짐 30분 타이머를 모두 중단하며, 그동안 화면이 꺼져 있어도 종료 판정을 하지 않는다. 재개 시 지속 시간 측정은 0부터 시작하고 세션 ID는 유지한다. 당일 취소 시 INTERVENTION\_CANCELLED\_TODAY와 SESSION\_ENDED(end\_reason=CANCELLED\_TODAY)를 기록하며 해당일 수집·개입을 종료한다.
- **확정:** MVP에서는 별도의 sessions 테이블을 만들지 않는다. session\_id로 연결된 이벤트로 세션 구간을 복원한다.

### 3.5 analysis\_attempts — 워커 진단 이력 (제안)

| 필드 | 용도 |
| --- | --- |
| attempt\_id, participant\_id | 각 분석 시도 식별 |
| started\_at, finished\_at | 시도 시간 |
| result | SUCCESS / FAILED |
| error\_code, error\_summary | 실패 분류·간단한 진단 |
| retry\_number | 해당 참여자의 시도 순서 |
| analysis\_version | 분석 코드·모델 버전 |

워커 로그를 간단히 남기는 대안도 가능하다. 최소한 **분석 실패 원인과 재시도 횟수**는 Supabase에서 확인할 수 있어야 한다.

## 4. 실험 단계와 워커의 데이터 계약

| 현재 단계 | 조건 | 변경 단계 | 처리 주체 |
| --- | --- | --- | --- |
| MEASURING | 5일 측정 완료 후 분석 착수 | ANALYZING | AnalysisWorker |
| ANALYZING | 자세 군집화 및 후보 저장 성공 | INTERVENING | AnalysisWorker(후보 저장·상태 변경 원자적 처리) |
| ANALYZING | 군집화 또는 후보 저장 실패 | FAILED | AnalysisWorker |
| FAILED | 분석 시도 횟수 3회 미만, 다음 cron 실행, 동일 참여자의 진행 중 작업 없음 | ANALYZING | AnalysisWorker |
| INTERVENING | 1주 개입 기간 경과 | 전이 없음 | 기간 종료 후 앱 미사용 전제; 앱 내부 자동 종료 처리 없음 |

- **확정:** ANALYZING과 FAILED 상태에서는 Android가 화면 개입을 시작하지 않는다.
- **확정:** FAILED 진입 시 오류 원인과 시도 횟수를 기록한다. 총 시도 3회 미만이면 다음 cron 실행에서 재시도하며, 3회 실패 시 FAILED를 유지하고 연구자가 확인한다.
- **확정:** Raspberry Pi의 단일 AnalysisWorker를 cron에서 실행할 때 flock으로 같은 잠금 파일을 사용해 중복 실행을 방지한다. 워커는 참여자를 순차 처리한다. 자세 후보 저장과 INTERVENING 전환은 Supabase PostgreSQL의 함수(RPC) 등 하나의 DB 트랜잭션으로 수행한다. 각각 별도 API 호출로 저장·전환하지 않는다.
- **확정:** 후보 0개는 분석 실패로 판정하고 FAILED로 전환한다.
- **확정:** Android는 5일 측정 종료 시 MEASUREMENT\_UPLOAD\_COMPLETED 이벤트를 로컬에 생성하며, 측정 기간의 모든 선행 샘플 업로드 성공을 확인한 다음 이 이벤트를 서버에 보낸다. 워커는 이 완료 이벤트를 확인한 참여자만 분석한다.
- **확정:** 분석은 총 3회(최초 1회 + 재시도 2회)까지만 시도한다. 실패 시 다음 cron에 재시도하고, 3회 실패하면 FAILED를 유지하며 연구자가 수동 확인한다.
- **확정:** 워커가 시작되면 기존 ANALYZING 상태도 복구 대상으로 조회한다. flock을 획득한 단일 워커만 실행된다는 전제에서 기존 ANALYZING은 이전 실행이 중단된 것으로 간주한다. 이전 시도 횟수가 3회 미만이면 새 시도 횟수를 분석 시작 전에 기록하고 재실행한다. 이미 3회면 더 실행하지 않고 FAILED로 기록한 뒤 연구자가 확인한다.
- 자동 분석 흐름에는 성공 후 재분석과 후보 교체를 포함하지 않는다.

## 5. 이벤트 카탈로그

| event\_type (제안) | 발생 시점 | 최소 속성 |
| --- | --- | --- |
| SESSION\_STARTED | 참여자가 개입을 수락한 시점 | session\_id, accepted\_at |
| CONFIRMATION\_SHOWN | 개입 시작 여부 알림 표시 | session\_id = NULL, occurred\_at |
| CONFIRMATION\_RESPONDED | 시작 수락·거절 | response: ACCEPT/DECLINE; 거절 시 session\_id = NULL, 수락 시 생성된 session\_id |
| INTERVENTION\_STARTED | 참여자가 수락하여 개입 시작 | target\_candidate\_id, 시작 방식 |
| TARGET\_POSTURE\_HELD | 목표 자세를 30초 유지 | held\_duration\_ms |
| OBSCURING\_STARTED | 점진적 화면 가림 개시 | 시작 시각 |
| INTERVENTION\_STAGE\_CHANGED | 채도·화면 가림 등 개입 단계 변화 | from\_stage, to\_stage |
| INTERVENTION\_PAUSED | 참여자가 일시정지하고 모든 지속 시간 타이머 중단 | 이전 개입 단계, 30초 자세 유지·30분 화면 꺼짐 타이머 무효화 |
| INTERVENTION\_RESUMED | 일시정지 해제, 지속 시간 타이머 새로 시작 | 재평가 결과, 가림 진행률·자세 유지·화면 꺼짐 시간 초기화 |
| INTERVENTION\_CANCELLED\_TODAY | 당일 개입·센서 수집 취소 | 취소 시각; 동일 세션에 SESSION\_ENDED도 기록 |
| SESSION\_ENDED | Active에서 화면 꺼짐 30분 지속 또는 당일 취소 | end\_reason: SCREEN\_OFF\_30\_MIN / CANCELLED\_TODAY |
| POSTURE\_SELECTED | 참여자가 자세 후보 선택 | candidate\_id |
| SENSOR\_UNAVAILABLE | 센서 미지원·권한 철회 | sensor\_type, reason |
| MEASUREMENT\_UPLOAD\_COMPLETED | 5일 측정 종료 후 해당 기간 센서 샘플 업로드가 모두 성공한 시점 | measurement\_started\_at, measurement\_ended\_at |
| SCREEN\_TURNED\_ON | 스마트폰 화면이 켜질 때 | occurred\_at |
| SCREEN\_TURNED\_OFF | 스마트폰 화면이 꺼질 때 | occurred\_at |
| TIMING\_INTERRUPTED | 기기 재부팅으로 진행 중인 지속 시간 판정 초기화 | reason: DEVICE\_REBOOT, interrupted\_timer\_type (위치 정보 제외) |
| UPLOAD\_FAILED | 전송 실패 | 오류 분류, 재시도 횟수 |
| EXPERIMENT\_PHASE\_CHANGED | 워커가 단계 변경 | from\_phase, to\_phase |
| ANALYSIS\_FAILED | 워커 분석 실패 | error\_code, retry\_number |

- **확정:** 개입 시작 거절 시 세션을 생성하지 않고 거절 사건을 기록한다. 10분 뒤 조건을 다시 평가하며, 나중에 수락하면 그때 새 세션을 생성한다. 개입 전환·거절 등의 사건을 구분하여 실험 흐름을 복원할 수 있어야 한다.
- **제안:** 위치 정보 유출을 피하기 위해 TRIGGER\_EVALUATED의 개별 위치 판정값이나 지오펜스 ENTER/EXIT 시각은 서버에 기록하지 않는다. 트리거 충족 여부와 개입 시작 사건으로 실험 흐름을 확인한다.
- **확정:** 샘플과 이벤트에 불필요한 디버그 메시지나 사용자 자유 입력을 포함하지 않는다.

## 6. 로컬 저장·동기화 계약

1. Android는 센서 샘플과 이벤트를 로컬에 먼저 기록한다. 집 좌표와 지오펜스 설정은 별도 로컬 설정으로 보관한다.
2. 네트워크가 가능하면 위치 정보를 제외한 전송 대상 레코드만 Supabase에 일괄 업로드한다. 1회 전송 배치는 최대 100개 레코드로 구성한다. 하루 1회 이상 업로드를 시도하며, 연결 복구 시 미전송 데이터를 재시도한다. 고정 실행 시각은 정하지 않는다.
3. 실패한 레코드는 원래 sample\_id/event\_id를 유지한 채 재시도한다. 성공 여부를 확인하기 전에는 삭제하지 않는다.
4. 서버는 sample\_id/event\_id에 고유성 제약을 적용해 중복 적재를 방지한다. **확정:** 이미 적재된 동일 ID·동일 내용의 레코드를 다시 전송한 경우에는 기존 데이터를 유지하고 업로드 성공으로 처리하는 멱등성 방식을 사용한다. 동일 ID에 다른 내용이 들어오면 성공으로 간주하지 않고 충돌을 기록한다.
5. 업로드 실패는 원인·횟수를 기록한다. 업로드 실패 때문에 센서 샘플이나 개입 이벤트가 사라져서는 안 된다.

- 샘플·이벤트 적재에는 Supabase Data API의 테이블 insert를 사용하며, 기존 행을 덮어쓰는 upsert는 사용하지 않는다. 중복 ID로 배치가 실패하면 서버 행을 조회해 received\_at을 제외한 전송 필드를 비교한다. 동일한 행은 완료 처리하고 내용이 다른 행은 충돌로 기록해 원본을 보존한 뒤, 나머지 미전송 건을 재시도한다.

**실험 규모에 맞춘 제안**

- Supabase PostgreSQL 테이블을 기본 적재 경로로 사용한다. 별도 Storage 파일 파이프라인이나 메시지 큐는 현재 확정된 범위에 포함하지 않는다.
- Android 로컬 저장에는 아키텍처의 LocalRepository를 사용한다. 구현 기술로 Room을 고려한다. 보존 기간은 연구 참여 동의서에 맞춰 추후 확정한다.
- 일반적인 배터리·성능 최적화보다 데이터 누락을 발견하고 개입 사건을 재구성할 수 있는 기록을 우선한다.

## 7. 개인정보와 품질 검증

**개인정보 관련 확정 정책**

- 위치 좌표는 Android 로컬 전용이며, 서버 요청 본문·이벤트 payload·진단 로그에서 제외한다.
- 참여자별 별도 이메일·비밀번호 인증은 실험용 MVP에서 구현하지 않는다.
- Android는 등록된 participant\_id를 사용해 해당 ID의 데이터만 조회·수정 대상으로 삼는다. ID만으로 요청자의 신원을 확인할 수는 없으므로 이를 본인 인증 또는 비공개 접근 보장으로 표현하지 않는다.
- 다만 접근 제한이 없더라도 관리자 권한 키(service\_role 등)를 Android에 포함해서는 안 된다. 연구 데이터의 공개 범위와 수집 최소화는 실제 실험 전에 확인한다.
- 동의 철회 및 서버 데이터 삭제는 참여자 ID만으로 요청을 즉시 실행하지 않고, 연구자가 참여자를 확인한 후 수동으로 처리한다. 보존 기간은 동의서가 정해질 때 확정한다.

**검증 항목**

| 검증 대상 | 확인할 내용 |
| --- | --- |
| 데이터 누락 | 측정 시각의 공백, 업로드 대기 건수, 전송 성공 건수 |
| 중복 적재 | 동일 sample\_id/event\_id 재시도 시 중복되지 않고 received\_at이 유지되는지 |
| 개입 재구성 | 세션 시작·알림 응답·채도 변화·화면 가림·종료를 시간순으로 복원할 수 있는지 |
| 워커 상태 | flock으로 중복 실행 차단, ANALYZING 복구, 시작 전 시도 횟수 기록, 최대 3회, 후보 저장·INTERVENING 전환 트랜잭션 처리 |
| 개인정보 | Supabase와 로그에 집 좌표·GPS 위치가 없는지 |
| 앱 상태 | 일시정지 시 수집·개입·두 지속 시간 타이머 중단, 재개 시 타이머·가림 초기화, 당일 취소 시 SESSION\_ENDED 기록·당일 수집 중단 |

## 8. 구현 전 미결정 사항

- [x] 센서 샘플링 1초 간격, 업로드 배치당 100개 레코드
- [x] 업로드는 하루 1회 이상 시도하고 네트워크 복구 시 재시도. 고정 시각은 두지 않음
- [x] 중력 벡터는 Android 기기 축 기준 원시 m/s², 조도 미지원·무효 값은 NULL, 화면 상태는 켜짐·꺼짐 이벤트로 기록
- [x] 중력 센서 미지원·오류 시 자세 샘플 생략 및 SENSOR\_UNAVAILABLE 기록, 침대 판정 UNKNOWN. 조도 결측은 NULL 기록하고 조도 트리거 미충족 처리
- [x] BedClassifier 입출력: 1초 간격 중력 벡터 시퀀스 입력 → IN\_BED / OUT\_OF\_BED / UNKNOWN 반환. 학습용 정답 라벨 계약은 Android 범위 밖
- [x] 입력 윈도우는 최근 10초·샘플 10개, 원시 입력 전달, 전처리는 BedClassifier 내부에서 수행
- [ ] 모델 내부 전처리의 구체적인 규격(학습 담당자가 전달)
- [x] session\_id는 수락 시 생성. Active에서 화면 꺼짐 연속 30분 또는 당일 취소 시 세션 종료, Paused에서는 종료 타이머 중단. 기기 시계는 보정하지 않고 이상 시각 점검; 재부팅 시 경과 시간 판정 초기화 및 중단 구간 기록
- [x] 취침·기상 시각 모두 기본값 없이 필수 입력하고 변경은 이후 트리거에 반영. 자정 넘김 지원
- [x] 1주 개입 이후 앱 미사용 전제. 종료 상태 전이·기간 만료 자동 중단 기능 구현하지 않음
- [x] 5일 측정 샘플의 업로드 완료 이벤트 확인 후 분석, 총 3회까지 시도하고 초과 시 FAILED 유지·연구자 수동 확인
- [x] 단일 워커 cron 실행을 flock으로 보호, 남은 ANALYZING을 다음 실행에서 재처리. 분석 시작 전 시도 횟수 기록, 최대 3회. 후보 저장·INTERVENING 전환을 단일 DB 트랜잭션으로 처리
- [x] 분석 성공 시 자세 후보 최소 1개 필수, 0개이면 FAILED 처리(기본 자세 없음)
- [x] 동의 철회와 서버 삭제는 연구자 확인 후 수동 처리
- [ ] 로컬·서버 보존 기간은 연구 참여 동의서에 맞춰 확정
- [x] PostgreSQL 타입·인덱스·초기 schema\_version 1·버전별 SQL 마이그레이션 정책 확정. session\_id=UUID, received\_at=서버 최초 적재 시각 포함
- [x] participants.selected\_candidate\_id로 선택 자세 저장, 선택 후보의 참여자 일치 검증
- [x] Paused의 모든 지속 시간 타이머 중단·재개 시 초기화, 당일 취소 시 SESSION\_ENDED 기록
- [x] 자세 후보 저장·INTERVENING 전환에 Supabase PostgreSQL RPC 등 단일 DB 트랜잭션 사용
- [x] 저장된 최근 실험 단계가 INTERVENING이면 서버 조회 실패·오프라인에도 개입 허용, 저장된 단계 없음·ANALYZING·FAILED면 개입 금지. 데이터는 로컬에 보존 후 재전송
- [x] MVP의 sessions 별도 테이블 제외, 개입 이벤트로 세션 복원
- [x] 불필요한 디버그 메시지·사용자 자유 입력은 서버 센서 샘플과 이벤트에서 제외
- [x] sample\_id/event\_id 고유성 보장, 동일 데이터 재전송은 멱등 성공 처리

### 8.1 확정된 구현 정책 (2026-11-25)

아래 구현 정책을 확정한다. 단, 로컬·서버 데이터 보존 기간은 연구 참여 동의서 확인 후 별도로 결정한다.

| 항목 | 확정안 | 근거·영향 |
| --- | --- | --- |
| 매일 업로드 시점 | **확정:** 로컬 저장을 우선하고 하루 1회 이상 업로드를 시도한다. 네트워크 복구 시 미전송 데이터를 재시도한다. 한 요청의 최대 배치는 100개 | 특정 시각에 실행되는 것을 보장할 필요는 없음. 전송 성공 전 로컬 데이터 유지 |
| 센서 미지원 | **확정:** 중력 센서가 없거나 값을 읽을 수 없으면 자세 샘플을 만들지 않고 SENSOR\_UNAVAILABLE 기록, 침대 판정 UNKNOWN으로 처리한다. 조도 센서 결측은 NULL을 저장하고 조도 트리거는 미충족 | 잘못된 값으로 개입하는 것을 방지 |
| 모델 전처리 인계 | **범위 정리:** Android 입력·출력 계약(10초·10개 원시 벡터, 세 가지 판정 결과)은 이미 확정. 모델 내부 계산식은 학습 담당자가 구현하고 통합 시 공유한다 | 데이터 계약에서 학습 알고리즘의 계산식까지 고정하지 않음 |
| 기상 시각 | **확정:** 온보딩에서 목표 취침 시각과 기상 시각을 모두 필수 입력받아 저장한다. 기본값 없이 입력하며 수정 시 이후 트리거에 적용한다. 자정을 넘기는 시간 구간을 지원한다 | 기존 트리거 조건의 종료 시점을 명확하게 설정 |
| 분석 완료·재시도 | **확정:** Android가 5일 측정 완료를 별도 이벤트로 기록하되, 선행 샘플 업로드 확인 후 완료 이벤트를 업로드한다. 워커는 완료 이벤트를 확인한 참여자를 분석한다. 단일 워커의 cron 실행은 flock으로 보호하고, 남은 ANALYZING은 다음 실행에서 재시도한다. 분석 시작 전에 시도 횟수를 기록하며 총 3회를 초과하지 않는다. 후보 저장과 INTERVENING 전환은 하나의 DB 트랜잭션으로 처리하고, 3회 실패 시 FAILED 유지·수동 확인 | 지연 업로드, 중복 실행, 도중 종료 및 부분 저장을 방지 |
| 보존·삭제·동의 | **부분 확정:** 동의 철회·서버 삭제는 연구자가 참여자를 확인한 뒤 수동 수행한다. 보존 기간은 연구 참여 동의서에 맞춰 추후 확정한다. | 삭제·철회 흐름은 확정, 보존 기간은 미결정 |
| SQL 타입·인덱스 | **확정:** participant\_id=TEXT PK, sample\_id/event\_id=UUID PK, 시간=TIMESTAMPTZ, 중력·조도=DOUBLE PRECISION, 이벤트 payload=JSONB, schema\_version=INTEGER(초기 1). 샘플과 이벤트에 (participant\_id, occurred\_at) 인덱스. 버전별 SQL 마이그레이션 사용 | 현행 논리 스키마와 중복 방지 정책을 실제 PostgreSQL 타입으로 연결 |
| 오프라인·서버 조회 실패 | **확정:** 이미 조회해 로컬에 저장한 실험 단계가 INTERVENING이면 오프라인에도 개입을 허용한다. 저장된 단계가 없거나 ANALYZING·FAILED면 개입하지 않는다. 센서·이벤트는 로컬에 저장하고 연결 후 동기화한다 | 오프라인 수집 정책과 단계별 개입 제한을 함께 유지 |

## 9. 참조

- [요구사항](https://app.notion.com/p/4211ce939b9581ee8ab3ec27820f468e)
- [아키텍처 ](https://app.notion.com/p/4211ce939b9581e48115d632e7525487)
- [역할분배](https://app.notion.com/p/4211ce939b9580d98ab7d42b20892c2f)
