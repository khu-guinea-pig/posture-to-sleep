# 아키텍처

> 원문: [Notion 아키텍처](https://app.notion.com/p/4211ce939b9581e48115d632e7525487) · 가져온 시각: 2026-11-25T08:29:41.726Z

## 1. 목표와 품질 기준

- <u>Android에서 센서·개입 이벤트를 수집해 로컬에 보존하고, 집 좌표·실제 GPS 위치를 제외한 데이터를 Supabase에 적재한다.</u>
- <u>집 위치 반경 100m 판정은 Android의 지오펜싱으로 처리하고, 집 좌표와 </u><u>`isAtHome`</u><u> 상태는 단말에만 저장한다.</u>
- 5일 측정 후 Raspberry Pi의 Python 워커가 자세를 군집화하고 실험 단계를 변경한다.
- Android는 Supabase에서 현재 실험 단계와 자세 후보를 조회하고, 참여자의 목표 자세 선택을 반영한다.
- 침대 안/밖 분류 모델은 Python에서 학습한 뒤 Android 앱에 내장한다. 실행 중 모델을 서버에서 내려받지 않는다.
- 본 서비스는 실험용 서비스로 데이터 수집 및 아이디어 검증에 그 목적이 있다. 모든 상황에 대한 대응과 상용 서비스 수준의 배터리 효율성, 성능 등을 지향하지 않는다.

**실험 목적에 따른 품질 우선순위**

- <u>데이터 신뢰성: 실험 결과에 영향을 줄 정도의 센서·이벤트 누락을 방지하고, 누락 여부를 확인할 수 있도록 기록한다.</u>
- <u>개입 정확성: 정의된 트리거와 상태 전이에 따라 개입이 실행되는지 실기기에서 검증한다.</u>
- <u>개인정보 보호: 집 좌표와 실제 GPS 위치는 Android 로컬에만 저장하고 서버 전송 데이터에서 제외한다.</u>
- <u>개발 우선순위: 위 세 항목을 우선 검증하며, 상용 서비스 수준의 배터리·성능 최적화와 모든 예외 상황에 대한 대응은 필수 범위로 설정하지 않는다.</u>

## 2. 시스템 경계 (C4 Container)

- **Android App:** <u>집 위치를 로컬에 저장하고 </u><u>`GeofencingClient`</u><u>로 반경 100m의 </u><u>`ENTER`</u><u>/</u><u>`EXIT`</u><u> 상태를 관리.</u> 조도·중력 벡터 수집, 앱 내장 모델로 침대 안/밖 판정, 트리거 평가, 개입 실행, 로컬 저장·전송, 실험 단계·자세 후보 조회 및 선택
- **Supabase (PostgreSQL):** <u>참여자 ID·설정(selected\_candidate\_id 포함), 센서·이벤트 데이터(received\_at 포함), 분석된 자세 후보, 실험 단계 저장. 이메일·비밀번호 회원 인증은 MVP 범위에서 제외</u>
- **AnalysisWorker (Raspberry Pi):** <u>측정 데이터 업로드 완료 이벤트를 확인하고 cron + flock 단일 워커로 순차 분석한다. 잔존 ANALYZING을 복구 대상으로 포함하고, 시작 전 시도 횟수를 기록한다. 후보 저장·INTERVENING 변경은 단일 트랜잭션으로 처리하며 최대 3회만 시도한다.</u>

**<u>컨테이너 다이어그램</u>**

```mermaid
flowchart LR
    P["참여자"]
    subgraph Phone["Android 단말"]
        App["Android App<br/>트리거·화면 개입<br/>침대 안/밖 모델 내장"]
        Geo["GeofencingClient<br/>ENTER / EXIT"]
        Local[("Local DB<br/>집 좌표·지오펜스 설정<br/>센서·이벤트")]
        App -->|"집 좌표와 반경 등록"| Geo
        Geo -->|"집 안/밖 상태 알림"| App
        App <--> Local
    end
    subgraph Cloud["Supabase"]
        Api["Supabase API"]
        Db[("PostgreSQL<br/>참여자·센서·이벤트<br/>자세 후보·실험 단계")]
        Api <--> Db
    end
    subgraph Pi["Raspberry Pi"]
        Cron["cron"]
        Worker["Python AnalysisWorker<br/>군집화·후보 저장·단계 전환"]
        Cron --> Worker
    end
    P -->|"집 위치 설정·개입 동의·자세 선택"| App
    App -->|"위치 좌표 제외한 센서·이벤트 업로드"| Api
    Api -->|"실험 단계·자세 후보 조회"| App
    Worker -->|"분석 결과·단계 기록"| Api
    Api -->|"측정 데이터 조회"| Worker
```

- 침대 안/밖 판정 모델은 앱에 내장한다. 실행 중 모델을 내려받지 않는다.
- 워커는 Supabase에서 데이터를 읽어 분석한다. <u>자세 군집화와 후보 저장에 성공하면 Supabase PostgreSQL 함수(RPC)를 통해 후보 저장과 ANALYZING → INTERVENING 변경을 하나의 DB 트랜잭션으로 완료한다. 서로 다른 API 호출로 나누어 성공 처리하지 않는다.</u> <u>분석에 실패하면 FAILED로 전환해 오류 원인과 재시도 횟수를 기록한다. 총 시도 횟수가 3회 미만인 경우만 다음 cron 실행에서 ANALYZING으로 변경해 재시도하고, 3회 실패하면 수동 확인한다.</u>
- 앱은 실험 단계를 조회하고 화면 개입을 제어한다. 실험 단계 전환은 앱이 결정하지 않는다.

**데이터 흐름**

1. <u>Android 내부: 참여자가 등록한 집 좌표를 로컬에 보관하고 지오펜스를 등록한다. </u><u>`ENTER`</u><u>/</u><u>`EXIT`</u><u> 이벤트로 </u><u>`isAtHome`</u><u> 갱신(초기 진입 판정 포함)</u>
2. <u>Android → Supabase: 집 좌표·실제 GPS 위치를 제외한 센서 샘플, 설정, 세션·개입 이벤트</u>
3. AnalysisWorker ↔ Supabase: 분석 대상 조회, 자세 후보 저장, 실험 단계 갱신
4. Supabase → Android: 현재 실험 단계와 자세 후보·선택값 조회
5. 침대 안/밖 분류 모델: Python에서 사전 학습 후 앱에 내장. 런타임 모델 전송 경로 없음

- 참여자별 별도 인증·접근 제한은 실험용 MVP에서 구현하지 않는다. <u>다만 집 좌표와 실제 GPS 위치는 Android 로컬에만 보존하고 Supabase에는 전송하지 않는다.</u> 기타 센서 데이터의 공개 범위와 최소 수집 여부는 실제 실험 전 확인한다.

## 3. 구성 요소 (C4 Component)

| 컴포넌트(가칭) | 실행 위치 | 책임 | 입력/출력 |
| --- | --- | --- | --- |
| <u>HomeGeofenceManager</u> | Android | <u>로컬 집 좌표·반경으로 지오펜스를 등록하고 </u><u>`ENTER`</u><u>/</u><u>`EXIT`</u><u>로 </u><u>`isAtHome`</u><u> 관리</u> | <u>로컬 집 좌표·GeofencingClient 이벤트 → 집 안/밖/미확인 상태</u> |
| SensorCollector | Android | <u>조도·중력 벡터를 1초 간격으로 수집하고 시각 부착(위치 좌표 업로드 제외). 원시 중력 벡터(m/s²) 유지. 중력 센서 미지원 시 자세 샘플 생략·오류 이벤트 기록, 조도 결측은 NULL</u> | <u>조도·원시 중력 벡터 → 샘플 또는 SENSOR\_UNAVAILABLE</u> |
| BedClassifier | Android | 내장된 학습 모델로 침대 안/밖 추론. <u>전처리는 BedClassifier 내부에서 수행, 결측·입력 부족·추론 오류는 UNKNOWN 처리</u> | <u>최근 10초의 1초 간격 원시 중력 벡터 10개(m/s²) → IN\_BED / OUT\_OF\_BED / UNKNOWN</u> |
| TriggerEvaluator | Android | <u>`isAtHome = true`</u><u>, 최근 10초 조도 중앙값 3 lux 미만, 침대 안 사용 5분, 시간대 조건 평가. BedClassifier 결과가 UNKNOWN이면 침대 안 조건 미충족</u> | <u>지오펜스 상태·샘플·분류 결과·설정 → 트리거</u> |
| ExperimentPhaseRepository | Android | <u>Supabase의 실험 단계 조회·로컬 캐시 갱신. 오프라인에는 마지막 캐시 사용; 캐시 없음·ANALYZING·FAILED면 개입 불허</u> | 참여자 ID → 실험 단계 |
| SessionManager | Android | <u>세션 시작·종료, 일시정지·재개·당일 취소 및 화면 상태 이벤트 기록. Paused에서는 화면 꺼짐 30분 타이머를 포함한 지속 시간 측정을 중단하고 재개 시 초기화. 당일 취소에는 SESSION\_ENDED(CANCELLED\_TODAY) 기록</u> | 트리거·화면 상태·사용자 입력 → 세션 상태 |
| InterventionController | Android | 목표 자세와의 각도 차이에 따른 채도 조절, 30초 유지 후 화면 가림 | 현재·목표 자세·세션 상태 → 화면 효과 |
| LocalRepository | Android | <u>집 좌표·지오펜스 설정과 미전송 샘플·이벤트를 로컬에 보존</u> | <u>집 좌표·샘플·이벤트 → 로컬 DB</u> |
| SyncWorker | <u>Android (개발자 A)</u> | <u>위치 좌표를 제외한 데이터를 100개 단위로 하루 1회 이상 전송 시도, 네트워크 복구 시 재시도. 5일 측정 데이터 업로드가 모두 성공하면 MEASUREMENT\_UPLOAD\_COMPLETED 전송</u> | <u>로컬 샘플·이벤트(위치 제외) → 개발자 C가 제공한 Supabase 적재 계약</u> |
| PostureCandidateRepository | Android | <u>자세 후보 조회·선택·기본값 처리. 해당 참여자의 후보만 선택 가능하며 participants.selected\_candidate\_id에 저장; NULL이면 빈도·최근 관측일 순 기본 후보 사용</u> | Supabase 후보·선택값 ↔ 앱 설정 |
| AnalysisWorker | Raspberry Pi | <u>MEASUREMENT\_UPLOAD\_COMPLETED 확인 후 cron 기반 군집화. 후보 저장·INTERVENING 전환은 PostgreSQL RPC로 원자적 처리. 분석 최대 3회, 이후 FAILED 유지·연구자 확인</u> | Supabase 센서 데이터 → 자세 후보·단계 |

- [ ] 실제 Android 모듈 및 의존 방향 결정

- <u>BedClassifier 모델 입력은 기기 X/Y/Z축의 원시 중력 벡터 시퀀스이고 출력은 IN\_BED / OUT\_OF\_BED / UNKNOWN이다. UNKNOWN은 침대 안 조건 미충족으로 처리한다. 조도·지오펜스는 TriggerEvaluator가 별도로 평가한다.</u>
- <u>BedClassifier 입력 윈도우는 최근 10초·10개 샘플로 확정한다. Android는 원시 중력 벡터를 전달하고 전처리는 BedClassifier 내부에서 수행한다.</u>

- [ ] BedClassifier 내부 전처리의 구체적인 계산 규격 인계

## 4. 런타임 흐름

### 측정 및 분석

1. 참여자가 설정·동의를 완료하면 측정 기간을 시작한다.
2. Android는 5일 동안 <u>센서 샘플을 1초 간격으로 수집하고 로컬에 저장한 뒤, 100개 단위 배치로 나누어</u> 매일 Supabase에 적재한다. <u>고정 시각 없이 하루 최소 1회 업로드를 시도하며 네트워크 복구 시 재시도한다.</u>
3. <u>Android가 5일간의 측정 샘플 업로드 성공을 확인한 뒤 MEASUREMENT\_UPLOAD\_COMPLETED 이벤트를 전송한다. Raspberry Pi AnalysisWorker는 cron 실행 시 동일 잠금 파일에 flock을 획득하고, 완료 이벤트 대상과 이전 실행에서 남은 ANALYZING 대상을 조회해 순차 처리한다.</u>
4. <u>워커는 실제 분석을 시작하기 전에 시도 횟수를 기록한다. 처음 분석할 때는 단계를 ANALYZING으로 변경하고, 이전 실행에서 남은 ANALYZING은 총 시도 횟수가 3회 미만일 때만 다음 시도 횟수를 기록해 재처리한다. 이미 3회에 도달했으면 FAILED로 변경해 연구자가 확인한다.</u>
5. <u>군집화로 자세 후보를 1개 이상 얻으면 Supabase PostgreSQL 함수(RPC)에서 하나의 DB 트랜잭션으로 후보를 저장하고 단계를 INTERVENING으로 변경한다. 후보가 0개이거나 분석·저장에 실패하면 FAILED로 변경하고 오류 원인·시도 횟수를 기록한다. 총 3회 미만인 경우 다음 cron에서 재시도하며, 이미 3회면 FAILED를 유지하고 연구자가 확인한다.</u>

### 개입 및 기록

1. <u>Android는 집 좌표를 로컬에 저장해 반경 100m 지오펜스를 등록하고, </u><u>`ENTER`</u><u>/</u><u>`EXIT`</u><u> 이벤트(초기 진입 판정 포함)로 </u><u>`isAtHome`</u><u>을 갱신한다. 미확인 상태에서는 집 안 조건을 충족한 것으로 보지 않는다.</u>
2. Android는 Supabase의 실험 단계를 조회하여 개입 가능 여부를 판단한다. <u>조회 실패·오프라인에서는 로컬에 저장된 최근 단계가 INTERVENING인 경우만 개입을 허용한다. 저장된 단계가 없거나 ANALYZING·FAILED이면 개입을 실행하지 않는다.</u>
3. <u>참여자는 자세 후보 중 목표 자세를 선택할 수 있다. 선택 시 해당 참여자의 후보인지 검증하고 participants.selected\_candidate\_id에 저장한다. 미선택(NULL) 시 (빈도, 마지막 등장 일자) 내림차순 첫 번째 후보를 적용한다. 군집 후보는 측정 중 관측된 스마트폰 사용 자세를 나타내며 실제 입면 순간의 자세임을 보장하지 않는다.</u>
4. <u>개입 기간에 TriggerEvaluator가 </u><u>`isAtHome = true`</u><u>를 포함한 조건을 만족하면 알림으로 개입 시작 여부를 묻는다. 거절 시 세션을 생성하지 않고 응답을 기록한 뒤 10분 후 재평가한다.</u>
5. <u>사용자가 수락하면 그 시점에 session\_id를 생성하고 세션을 시작한다.</u> 현재·목표 자세의 각도 차이에 따라 채도를 조절하고, 목표 자세를 30초 유지하면 화면 가림을 시작한다.
6. <u>화면 켜짐·꺼짐은 센서 샘플 컬럼이 아닌 상태 변경 이벤트로 기록한다. Active 상태에서 화면이 30분 연속 꺼지면 SESSION\_ENDED(SCREEN\_OFF\_30\_MIN)로 종료한다. Paused에서는 센서 수집·개입·30초 자세 유지·30분 화면 꺼짐 타이머를 중단하며 화면 꺼짐으로 종료하지 않는다. 재개 시 기존 session\_id를 유지하고 타이머와 가림 진행률을 0부터 시작한다. 당일 취소 시 INTERVENTION\_CANCELLED\_TODAY와 SESSION\_ENDED(CANCELLED\_TODAY)를 기록하고 당일 수집·개입을 중단한다.</u>
7. <u>샘플과 이벤트는 먼저 로컬에 기록하고 SyncWorker가 위치 좌표를 제외한 데이터만 Supabase에 전송한다.</u>

- [ ] 정상 흐름 시퀀스 다이어그램
- [ ] 네트워크 단절/권한 철회 시퀀스
- [x] <u>실험 단계 조회 실패 시 마지막 로컬 단계 캐시가 INTERVENING이면 개입 허용, 그 외에는 불허</u>

## 5. 상태 전이 명세

### 5.1 실험 단계 (Supabase 저장, AnalysisWorker 변경)

| 단계 | 조건 | 다음 단계 |
| --- | --- | --- |
| `MEASURING` | 최초 측정 기간(5일) | 워커가 측정 완료 데이터의 분석 시작 → `ANALYZING` |
| `ANALYZING` | 군집화·자세 후보 저장 진행 | <u>성공 → 후보 저장·INTERVENING 전환을 하나의 트랜잭션에서 수행; 비정상 종료 → 다음 단일 워커 실행에서 재시도(3회 제한)</u> |
| <u>`FAILED`</u> | <u>분석 또는 후보 저장 실패, 실패 원인·시도 횟수 기록</u> | <u>총 시도 3회 미만이고 진행 중 작업이 없으면 다음 cron에 ANALYZING 재시도. 3회 실패 후에는 FAILED 유지·연구자 확인</u> |
| `INTERVENING` | Android가 서버 단계를 조회하여 개입 수행(1주) | <u>별도 완료 단계나 자동 중단 로직 없음. 실험 종료 후 앱을 사용하지 않는 것으로 운영</u> |

- Android는 자체 날짜 계산만으로 `INTERVENING`으로 전환하지 않는다.
- <u>분석 성공 조건은 자세 후보 1개 이상의 저장이다. 후보가 0개라면 FAILED로 전환하고 재시도하며 기본 자세로 개입하지 않는다.</u> <u>`FAILED`</u><u>에서는 자동으로 개입 단계로 전환하지 않으며, 재시도에 성공한 경우에만 </u><u>`INTERVENING`</u><u>으로 전환한다.</u>
- <u>`ANALYZING`</u><u>과 </u><u>`FAILED`</u><u> 상태에서 Android는 화면 개입을 시작하지 않는다. 중복 분석 실행 방지와 실패 원인·횟수 기록은 워커가 담당한다.</u>

### 5.2 세션 상태 (Android)

| 상태 | 진입 조건 | 다음 동작 |
| --- | --- | --- |
| Idle / Monitoring | 개입 가능 단계에서 트리거 감지, <u>세션 없음</u> | 조건 충족 → Confirmation |
| Confirmation | 트리거 조건 충족, 알림 표시, <u>세션 없음</u> | <u>수락 → session\_id 생성 후 Active, 거절 → 세션 생성 없이 거절 기록·10분 후 재평가</u> |
| Active | 참여자 개입 시작 수락, <u>세션 시작</u> | <u>일시정지 → Paused, 당일 취소 → CancelledToday + SESSION\_ENDED(CANCELLED\_TODAY), 화면 꺼짐 연속 30분 → Closed + SESSION\_ENDED(SCREEN\_OFF\_30\_MIN)</u> |
| Paused | 일시정지 | <u>수집·개입 및 자세 유지 30초·화면 꺼짐 30분 타이머 모두 중단, 화면 꺼짐으로 세션 종료하지 않음. 재개 시 같은 session\_id로 재판정, 타이머·가림 진행률 초기화</u> |
| CancelledToday | 당일 취소 | <u>SESSION\_ENDED(end\_reason=CANCELLED\_TODAY) 기록, 세션 종료 및 해당일 수집·개입 중단</u> |
| Closed | <u>Active 중 화면 꺼짐 연속 30분</u> | <u>SESSION\_ENDED(end\_reason=SCREEN\_OFF\_30\_MIN) 기록</u> |

### 5.3 화면 개입 단계 (Android)

- 자세 유도: 목표·현재 자세의 각도 차이로 채도 조절
- 목표 자세 30초 유지: 화면 가림 개입 시작
- 화면 가림: 점진적 가림 진행. <u>일시정지 후 재개 시 가림 진행률과 자세 유지·화면 꺼짐 지속 시간은 모두 0부터 시작</u>
- 화면 가림 강도·속도와 최종 팝업 조건은 추후 결정

- [ ] 알림 중복 방지 및 거절 후 10분 재평가 테스트
- [ ] 프로세스 종료 후 상태 복구

- <u>기기 시계 이상 시 발생 시각은 보정하지 않고 분석 단계에서 확인한다. 기기 재부팅 시 진행 중인 지속 시간 판정은 초기화하고 중단 구간으로 기록한다.</u>

- [ ] <u>화면 켜짐/꺼짐을 이벤트로 기록하고 30분 화면 꺼짐 판정과 함께 실기기에서 검증</u>

- <u>실험 종료 후에는 앱을 사용하지 않으므로 별도의 기간 만료에 따른 자동 개입 중단은 구현하지 않는다. 실험 단계는 INTERVENING으로 유지한다.</u>

- [x] <u>오프라인·서버 단계 조회 실패 시 마지막 로컬 단계가 INTERVENING인 경우에만 개입하고, 샘플·이벤트는 로컬 저장 후 연결 복구 시 동기화</u>

## 6. 기술 제약 및 위험

- [ ] Android 센서별 백그라운드 가용성 및 화면 꺼짐 이벤트 처리 검증
- [ ] 다른 앱 위 오버레이 구현·권한과 화면 가림 적용 범위 검증
- [ ] 팀에서 구현 가능성을 확인한 흑백 전환 방식의 기기·OS별 동작 범위 검증
- [ ] <u>지오펜싱 위치 권한(정밀 위치·백그라운드 위치) 요청과 거부·철회 처리 검증</u>
- [ ] <u>지오펜스 등록 직후 초기 진입 판정, 이벤트 지연·누락, 기기 재부팅·등록 복구, 경계 오차 검증</u>
- [ ] <u>집 좌표·실제 GPS 위치가 Supabase 요청 본문·진단 로그에 포함되지 않는지 검증</u>
- [ ] <u>참여자별 접근 제한이 없는 실험용 구성에서 기타 센서 데이터의 노출 위험 검토</u>
- [ ] Supabase 관리자 권한 키(service\_role 등)가 Android 앱에 포함되지 않도록 확인
- [ ] Foreground Service/배터리 정책/OS 버전 차이
- [ ] 학습한 침대 안/밖 분류 모델의 앱 내장 형식·추론 성능 검증(모델 변경 시 앱 업데이트 필요)
- [x] <u>단일 Raspberry Pi 호스트에서 cron 실행 시 flock으로 중복 실행 방지하고, 남은 ANALYZING은 다음 실행에 최대 3회 범위에서 복구</u>
- [ ] <u>Raspberry Pi 또는 cron 자체가 실행되지 않는 장애의 감지·운영자 알림 방식</u>
- [x] <u>분석 최초 1회·재시도 2회로 최대 3회, 이후 FAILED 유지·연구자 수동 확인</u>
- [x] <u>cron + flock 단일 워커로 순차 처리, 잔존 ANALYZING을 다음 실행에서 복구. 시작 전 시도 횟수 기록(최대 3회), 자세 후보 저장·INTERVENING 전환은 단일 DB 트랜잭션</u>

## 7. 공통 설계 원칙

- 이벤트에 일관된 식별자·타임스탬프를 사용한다.
- 네트워크 전송 실패가 센서 데이터 유실로 이어지지 않게 설계한다.
- 원시 데이터와 진단 로그를 구분한다.
- 실험 단계의 최종 변경 책임은 AnalysisWorker, Android 세션 상태는 SessionManager, 화면 개입 진행 상태는 InterventionController가 담당한다.
- 실험 단계와 분석 결과를 Supabase에 저장하며, Android는 해당 값을 조회한다. 침대 안/밖 모델은 앱에 내장하므로 모델 다운로드 API를 만들지 않는다.
- <u>집 좌표 및 실제 GPS 위치는 Android 로컬 전용이다. Supabase로 전송되는 센서·설정·이벤트와 로그에서 위치 좌표를 제외한다.</u>
- <u>서버 스키마는 참여자 TEXT PK, 샘플·이벤트 UUID PK, session\_id UUID nullable, participants.selected\_candidate\_id UUID nullable(FK), occurred\_at/received\_at TIMESTAMPTZ(후자는 서버가 최초 적재 시 설정), DOUBLE PRECISION 센서 값, JSONB 페이로드 및 (participant\_id, occurred\_at) 인덱스를 기준으로 한다. schema\_version은 초기값 1이고 SQL 마이그레이션으로 변경한다.</u>
- <u>개발자 A가 Android SyncWorker를 구현하고 개발자 C가 Supabase 테이블·적재 인터페이스·멱등 처리·원자적 갱신 RPC를 제공한다.</u>
- <u>서버 데이터 삭제 및 동의 철회는 참여자 확인 후 연구자가 수동 처리한다. 보존 기간은 연구 참여 동의서 확정 시 결정한다.</u>

## 8. 참조

- [요구사항](https://app.notion.com/p/4211ce939b9581ee8ab3ec27820f468e)
- [역할분배](https://app.notion.com/p/4211ce939b9580d98ab7d42b20892c2f)
- [아이디어 제출 (9주차)](https://app.notion.com/p/41b1ce939b9580f197c1e3d369a97bbc)
