# posture-to-sleep

취침 전 침대에서 스마트폰을 사용하는 상황을 감지해, 측정 기간에 관측된 자세 중 선택한 목표 자세로 유도하고 스마트폰 사용 중단을 돕는 Android 수면 넛지 앱

> 상태: 개발 준비 중 (최소 Android 12, 세부 구현은 개발하며 결정)

## 동작 방식

1. **트리거**: 다음 조건을 모두 만족하면 알림으로 개입 시작 여부를 묻는다.
   - 로컬 지오펜스로 집 안임을 확인 (기본 반경 100m)
   - 최근 10초 조도 중앙값 < 10 lux
   - 앱 내장 모델이 침대 안으로 판정한 상태에서 스마트폰 사용 5분
   - 목표 취침 시각 30분 전부터 기상 시각까지
2. **넛지 1 · 목표 자세 유도**: 목표 자세에서 벗어나면 단계적으로 알린다. 벗어나기 시작하면 화면 테두리, 더 벗어나면 휴대폰 흑백으로 바뀐다. 기준 각도는 실험하며 정한다.
3. **넛지 2 · 스마트폰 사용 중단**: 목표 자세를 30초 유지하면 점진적 화면 가림을 시작한다. 목표 취침 시각까지 화면 모서리부터 가린 면적이 늘어나며, 가림은 반투명이라 화면을 계속 쓸 수 있다.

모든 넛지는 사용을 막지 않는다. 사용자는 약간 불편한 상태로 계속 쓸 수도 있다.

## 목표 자세는 어떻게 정하나

1. 시작일부터 토요일 밤까지 개입 없이 자세 데이터를 측정하고(분석에는 목·금·토 밤만 쓴다), 원시 중력 벡터를 1초 간격으로 기록한다.
2. 외부 Python 워커가 측정 기간에 관측된 스마트폰 사용 자세를 군집화해 후보를 저장한다. 이 후보를 실제 수면 진입 순간의 자세로 단정하지 않는다.
3. 참여자가 앱에서 목표 자세 후보를 선택한다. 선택하지 않으면 빈도와 마지막 관측일 순으로 첫 번째 후보를 사용한다.

## 관련 저장소

- [bed-entry-demo](https://github.com/hyroh5/bed-entry-demo): 입면 자세 데이터 수집 앱(iOS)과 분석 노트북. 군집화, 목표 자세 검증, 침대 안/밖 비교를 담고 있다.

## 프로젝트 문서

| 문서 | 내용 |
| --- | --- |
| [제품 동작과 검증 기준](docs/requirements.md) | 제품 범위, 사용자 시나리오, User Story와 인수 기준 |
| [시스템 구조와 상태 전이](docs/architecture.md) | Android·Supabase·분석 워커의 경계, 상태 전이와 기술 제약 |
| [데이터·API 규약](docs/data-contract.md) | 데이터·이벤트 의미, 저장·전송 규칙, 호출 순서와 오류 처리 |
| [역할 분배](docs/roles.md) | 개발자 A/B/C의 책임, 공동 인터페이스와 개발 순서 |

위 네 문서는 Notion 원문을 바탕으로 작성하고 이후 결정 사항을 반영해 수정했다. 각 파일 상단에 원문 링크와 최초 가져온 시각을 적었다.

## 개발 환경

- Android 12 이상
- Supabase: 위치 좌표를 제외한 센서 샘플·이벤트 적재, 실험 단계와 자세 후보 저장
- Raspberry Pi의 Python 워커: 측정 데이터 분석과 실험 단계 전환

## 앱 구조

현재는 단일 `app` 모듈의 컴파일 가능한 초기 뼈대다. `com.example.posturetosleep`은 임시 패키지명이다.

| 경로 | 담당 경계 | 현재 내용 |
| --- | --- | --- |
| `app/src/main/java/com/example/posturetosleep/core` | A ↔ B, C → A | 앱 상태·명령과 침대 분류 모델 인터페이스 |
| `app/src/main/java/com/example/posturetosleep/data` | A/B ↔ C | Supabase 전송 DTO와 API 인터페이스 |
| `app/src/main/java/com/example/posturetosleep/ui` | B | 온보딩·홈·자세 후보 선택·개입 화면과 화면 효과(흑백·가림). `AppState`를 읽고 `AppCommand`를 보낸다 |

Android SDK와 JDK 21을 설치한 뒤 `./gradlew :app:assembleDebug`로 빌드한다.

### 실기기 준비(화면 효과)

- 다른 앱 위의 화면 가림·자세 테두리: 앱 권한 화면에서 "다른 앱 위에 표시"를 허용한다.
- 휴대폰 기본 흑백: 일반 앱이 받을 수 없는 권한이라 연구자가 PC에서 기기마다 한 번 부여한다. 부여하지 않으면 흑백만 건너뛴다.
  `adb shell pm grant com.example.posturetosleep android.permission.WRITE_SECURE_SETTINGS`

## Supabase 연결 주입

서버 주소와 publishable key는 코드에 넣지 않고 빌드 때 `BuildConfig.SUPABASE_URL`·`SUPABASE_PUBLISHABLE_KEY`로 주입한다. 사용자 수준 `~/.gradle/gradle.properties`(또는 `GRADLE_USER_HOME`의 같은 파일)에 `SUPABASE_URL=https://<project-ref>.supabase.co`, `SUPABASE_PUBLISHABLE_KEY=<publishable key>`를 적거나 같은 이름의 환경 변수로 준다. 값이 없으면 빈 문자열이 되어 서버 호출을 건너뛴다. secret/service_role 키는 어디에도 두지 않는다.

## Supabase 스키마 관리

DB 스키마의 변경 이력은 `supabase/migrations/`의 SQL 파일로 관리한다. Supabase GitHub 통합의 작업 디렉터리는 저장소 루트(`.`)이며, `main`에 병합된 새 마이그레이션을 운영 프로젝트에 적용하도록 설정할 수 있다. 이 방식에는 별도 GitHub Action이 필요하지 않다. 첫 앱 스키마 SQL은 `supabase/migrations/20261125105644_initial_schema.sql`에 작성되어 있으며, 원격 적용 여부는 별도로 확인해야 한다.

원격 DB는 PostgreSQL 16이고, 현재 고정된 Supabase CLI 3.4.0은 로컬 DB 버전으로 16을 지원하지 않아 로컬 설정은 17이다. 따라서 로컬 테스트에 통과한 SQL도 운영에 적용하기 전에 PostgreSQL 16 호환성을 검토한다.

1. Node.js 20 이상과 Docker 호환 런타임을 준비하고 `npm ci`로 고정된 Supabase CLI를 설치한다.
2. `npx supabase migration new <변경_이름>`으로 SQL 파일을 만든 뒤 변경 사항을 작성한다.
3. `npx supabase start`와 `npx supabase db reset`으로 **로컬 DB**에서 처음부터 적용되는지 확인한다. `db reset`은 로컬 데이터를 지운다.
4. SQL과 관련 코드·문서를 함께 PR로 검토하고 `main`에 병합한다. GitHub 통합에서 **Deploy to production**을 켜고 배포 브랜치를 `main`으로 지정하면 새 마이그레이션이 자동 적용된다.

대시보드에서 스키마를 직접 변경했다면 다음 SQL을 쓰기 전에 `npx supabase link --project-ref yxxdhokcabvqjiedyhdl`와 `npx supabase db pull --remote`로 변경을 마이그레이션에 반영한다. 운영 DB에는 GitHub 통합과 로컬 `db push --remote`를 중복 사용하지 않는다. 연결 정보와 비밀번호는 저장소에 커밋하지 않는다. [Supabase GitHub 통합](https://supabase.com/docs/guides/deployment/branching/github-integration) · [마이그레이션 워크플로](https://supabase.com/docs/guides/local-development/cli-workflows)
