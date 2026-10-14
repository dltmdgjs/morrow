# AI 기반 건강 코칭 서비스

## 소스 코드 · 현재 실행 안내 (2026-10-03)

이 저장소에는 새 Android 클라이언트와 기존 Spring 서버를 함께 관리합니다. 아래의 기존 프로젝트 소개와4.8.1 검증 기록은 보존하되, 새 클라이언트의 실제 지원 범위는 [MorrowAndroid 안내](MorrowAndroid/README.md)를 기준으로 확인하세요.

| 위치 | 내용 |
| --- | --- |
| `MorrowAndroid/` | Java/XML 기반 새 앱. 오늘·기록·코치, 인증·건강 목표, 기록 CRUD, 채팅방, 주변 식당 |
| `myserver/` | Java17·Spring Boot·JPA 서버. MySQL 건강 기록, AI/RAG, 인증, 목표 계산, 식당·공식 메뉴 비교 |

기존 픽셀 앱 `MyApplication/`은 이 저장소의 관리 대상이 아닙니다. 비밀키·로컬 환경·빌드 결과·개발 캐시·기기/DB 자동화 스크립트·원본 실행 로그·캡처는 등록하지 않습니다. 기존 로컬 파일은 삭제하지 않습니다.

### 빌드와 실행

- Android Studio에서 `MorrowAndroid/`를 엽니다. JDK17·Android SDK37이 필요하며 SDK 위치는 본인 환경에 설정합니다. `./gradlew :app:assembleDebug`로 빌드합니다.
- debug 서버 주소는 에뮬레이터용 `http://10.0.2.2:8080/`입니다. 실기기와 배포 주소는 [앱 안내](MorrowAndroid/README.md)의 별도 설정을 사용합니다.
- 서버는 `myserver/`에서 JDK17로 실행합니다. MySQL과 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, 32바이트 이상 서명 재료를 담은 `JWT_SECRET`을 본인 실행 환경에 설정하세요. 실제 값은 Git이나 채팅에 올리지 않습니다.
- AI와 Places는 기본 비활성입니다. 별도 활성화에는 본인 키·결제·할당량 설정이 필요합니다. [Google 설정과 비용 안내](MorrowAndroid/GOOGLE_MAPS_SETUP.md)를 확인하세요.
- 코치의 국민체력100 운동 자세 영상은 별도 활성화합니다. 인증키를 서버에만 등록하는 방법은 [운동 영상 설정 안내](myserver/EXERCISE_GUIDES.md)를 확인하세요.
- 기존 MySQL의 정식 배포는 백업·마이그레이션 절차를 따르세요. 소스 등록 작업은 서버 재시작이나 DB 변경을 수행하지 않습니다.

### 추천 운동 → 오늘의 운동 체크리스트 (2026-10-10)

오늘 운동 추천에는 실제 `ExerciseMaster`에서 확인한 운동명·수행 시간·추천 이유와 ‘운동 계획 만들기’ 카드가 제공됩니다. 카탈로그에 적절한 운동이 없거나 제안 검증이 실패하면 텍스트 안내만 제공하며 임의 운동 ID나 AI 칼로리로 계획을 만들지 않습니다. 내일·다른 날짜를 명시한 추천은 오늘 계획으로 변환하지 않습니다.

사용자가 생성 확인창에서 동의하면 코치의 **오늘의 미션 바로 아래 오늘의 운동**에 체크리스트가 저장됩니다. 추천과 계획 생성은 운동 기록을 만들지 않습니다. 운동을 마치고 체크하면 **계획에 적힌 시간**으로 기존 운동 기록 API의 MET·체중·소모량 계산과 보상 처리가 같은 트랜잭션에서 수행됩니다. 실제 수행 시간이 다르면 기록 탭에서 수정하세요. 체중이 없으면 체크는 미완료로 남고 체중 기록 화면으로 안내합니다.

- 같은 추천의 중복 생성, 같은 항목의 재체크·동시 요청은 기록을 추가 생성하지 않습니다. 불확실한 저장 응답은 GET으로 확인하며 자동 POST 재전송을 하지 않습니다.
- 하루 여러 계획을 저장할 수 있으며 기존 완료 항목을 덮어쓰지 않습니다. 완료 체크는 일방향입니다. 일반 기록 수정·삭제는 기록 탭에서 하며, 채팅 삭제가 계획을 지우거나 수동 삭제한 운동 기록을 다시 체크해서 복구하지 않습니다.
- 한국 시간 오늘만 생성·완료할 수 있습니다. 과거 날짜 조회는 읽기 전용이며 다음 날의 계획으로 자동 이월하지 않습니다. 운동당 1~180분, 최대 5개·합계 240분, 하루 최대 100개 계획입니다.
- 기존 채팅 `presentation` v1에 `WORKOUT_OPTIONS`를 추가하여 답변과 함께 저장합니다. 재진입에서도 처음 추천한 운동을 복원합니다. 구형 앱과 그래픽이 없는 이전 답변은 기존 텍스트를 유지합니다.

인증·회원 소유권 검증을 적용한 새 API는 `/api/members/{memberId}/workout-plans`의 `GET ?date=YYYY-MM-DD`, `POST {sourceMessageId,date}`, 그리고 `POST /{planId}/items/{itemId}/complete {date}`입니다. 응답은 해당 날짜의 계획 전체를 반환합니다. 생성·완료 요청에서 클라이언트의 임의 운동·시간·칼로리는 사용하지 않습니다.

배포에는 서버와 새 Android 빌드가 모두 필요합니다. 새 `workout_plans`·`workout_plan_items` 테이블만 추가하고 기존 건강 기록은 변경하지 않습니다. `ddl-auto=validate` 환경은 [MySQL 스키마](myserver/sql/workout_plans.mysql.sql) 또는 [PostgreSQL 스키마](myserver/sql/workout_plans.postgresql.sql)를 운영자가 백업·검수 후 적용하세요. 개발 `update` 설정은 새 서버 시작 시 테이블을 추가할 수 있습니다. 최초 구현에서는 실행 중 서버·DB·실사용 앱에 적용하지 않았으며, 아래 실제 적용은 사용자가 별도로 요청한 로컬 개발 환경에서만 수행했습니다. 이전 버전으로 돌아갈 때 새 테이블을 삭제하지 않고 유지합니다.

최초 구현 검증: 서버 전체 1,528개 중 1,522개 통과·기존 PostgreSQL 환경 검사 6개 제외, 실패·오류 0개입니다. H2 HTTP 검사로 실제 채팅 저장→추천 카드 복원→계획 생성→완료 기록과 MET 계산을 확인했고, 동시 요청·재전송·체중 부족 롤백·회원 소유권·채팅/기록 삭제 이후 중복 방지를 검사했습니다. 제공자는 대체 모델과 로컬 HTTP 응답을 사용했으며 필수 도구 호출 순서, 최종 답변의 도구 제거, 비오늘 요청과 개인 정보 제한도 검사했습니다. 전체 검사에서 드러난 공유 H2 `create-drop` 충돌을 검사 환경별 DB 분리로 수정했으며 운영 설정은 변경하지 않았습니다. `bootJar` 빌드도 성공했습니다.

최초 Android 검증은 단위 581개와 격리 `.e2e` 화면 검사 61개(운동 계획 15·기존 코치 홈 10·미션 8·기록 분석 9·스크롤 8·키보드 4·기존 GUI 7)가 통과했습니다. 동의/거절·미션 아래 배치·중복 클릭·서버 실패·체중 안내 유지·응답 유실 후 GET 복구·백그라운드 재진입·자동 기록 후 홈/달력 갱신·1.8배 글씨를 확인하고 합성 카드 캡처를 시각 검수했습니다. debug/e2e/검사 APK 빌드 성공, lint 오류 0개·기존 경고 13개입니다. 이때는 별도 앱과 메모리 계정·로컬 응답만 사용했습니다. 이 격리 61개 결과와 lint 결과는 아래 실제 적용 검사에서 새로 실행한 결과와 구분합니다.

#### 실제 개발 서버·앱 적용 및 운동 자동 기록 검증

사용자 요청과 개인 건강 정보의 OpenAI 전송 동의를 받고 기존 로그인 계정으로 검증했습니다. MySQL 전체 백업 후 검수된 두 테이블만 추가했고, 기존 16개 테이블은 마이그레이션과 서버 재시작 전후 건수·해시가 같았습니다. 서버는 기존 `ai,knowledge` 설정을 유지하고 `ddl-auto=validate`·카탈로그 자동 가져오기 비활성으로 검증 후 재시작했습니다. 기존 앱에 `adb install -r`로 설치했으며 설치 직전·직후 암호화 세션·사용자 설정·위치 동의 파일의 해시가 같았습니다. 만료된 토큰은 정상 앱 진입으로 갱신했으며 앱 초기화·재가입·임의 로그인은 하지 않았습니다.

첫 실제 추천은 텍스트만 반환했습니다. ‘식사·운동 기록을 참고해서 운동을 추천’이라는 요청에서 참고 자료의 ‘식사’를 추천 대상으로 잘못 분류한 것이 원인이었습니다. 코칭 요청의 명시적인 추천 대상을 우선하도록 수정했고, 반대 방향인 식단 추천·복합 추천·범위/의료/기간 제한은 회귀 검사로 유지했습니다. 첫 대화는 삭제하지 않고 같은 방에서 수정 후 추천을 한 번 새로 받았습니다.

실제 결과는 다음과 같습니다.

- 실제 카탈로그의 운동 3개 추천 카드 → 사용자 확인창 → 오늘의 미션 아래 오늘의 운동 체크리스트 표시.
- 추천과 계획 생성 단계에서는 운동 기록이 추가되지 않음. 완료 체크한 한 항목만 자동 기록되며 실제 MET·기존 체중·계획 시간으로 계산한 값과 일치.
- 같은 완료 API 재요청과 앱 재진입 후에도 기록은 정확히 1건. 완료 상태·오늘 운동 소모량·달력의 운동 점 표시 갱신 확인.
- 기존 프로필·식사·체중·운동 기록 값과 인증 정보 보존. DB의 회원·식사·체중 및 카탈로그 해시도 보존되며, 검증용 대화 1개·메시지 4개·계획 1개·계획 항목 3개·운동 기록 1개와 정상 완료 보상만 추가됨. 정상 토큰 갱신도 별도로 확인.
- 검증 대화·계획·테스트 운동 기록은 요청 범위에 따라 삭제하지 않고 남김. 테스트 완료 항목만 캡처해 시각 검수하며 개인 추천 이유·기존 대화는 캡처/공개하지 않음.

수정 후 서버 전체 검사 1,545개 중 1,539개 통과·기존 PostgreSQL 검사 6개 제외·실패/오류 0개, 관련 회귀 검사 79개 통과, `bootJar` 성공입니다. Android 단위 검사 581개를 재실행해 모두 통과했고 debug/검사 APK 빌드와 실계정 기기 검사 2개(실제 여정·체크포인트 합성 검사)가 통과했습니다. 단일 계정의 개발 환경 종단간 검증이며, 추천의 임상적 적합성·모든 사용자/기기·운영 배포 품질까지 보장하는 검사는 아닙니다.

실계정 검사 `LiveWorkoutPlanVerificationTest`는 기본 실행에서는 외부 AI·건강 쓰기를 생략합니다. 아래 명령은 개발 계정의 건강 정보 전송과 테스트 운동 기록 1건 추가에 별도로 동의한 경우에만 사용하세요. 기존 암호화 세션을 읽기 전용으로 사용하며 검사 전 토큰 유효 기간이 5분 이상이어야 합니다. 재실행 시 기존 체크포인트가 있으면 `resumeVerification=true`로 같은 여정만 재검사하며, 불확실한 생성·완료 요청을 자동 재전송하지 않습니다.

```sh
adb shell am instrument -w -e class com.daniel.health.morrow.remote.LiveWorkoutPlanVerificationTest -e liveWorkoutPlan true com.daniel.health.morrow.test/androidx.test.runner.AndroidJUnitRunner
```

앱 cache의 `live-workout-plan-verification.json`만 비식별 결과 보고서로 내보낼 수 있습니다. 개인 기록 원본과 식별자를 가진 `live-workout-plan-private-checkpoint.json`은 내보내거나 Git에 등록하지 않습니다. 실제 적용의 백업·원본 로그·테이블 해시·로컬 결과·완료 항목 캡처는 Git에서 제외된 `myserver/verification/workout-live/`에만 보관합니다. 중단 후 재개 검사에서 발견된 JSON nullable 속성 생략 문제는 값·ID·배열 순서를 보존하는 비교로 수정했고, 최초 건강 데이터 기준을 다시 설정하지 않았습니다.

#### 운동 추천의 유사 항목 중복 보정 (2026-10-10)

오늘의 운동 카드는 대안 중 하나를 고르는 목록이 아니라 확인 후 모두 계획으로 저장되는 한 회차의 운동입니다. 운동 ID만 다른 걷기 속도별·자전거 종류별 후보를 동시에 제시하던 문제를 신규 추천 생성 단계에서 보정합니다.

- 일반 추천은 적합한 주 운동 하나와 필요한 경우의 보완 근력·이완 활동을 찾습니다. 특정 운동 요청은 그 운동 하나만 추천할 수 있으며, 보통 1~3개로 구성하되 정해진 개수를 억지로 채우지 않습니다.
- 한 번의 카탈로그 도구 호출에서 최대 3개 검색어를 함께 검색하고 실제 후보 최대 15개를 반환합니다. 같은 검색어·운동 ID는 중복 조회/반환하지 않으며 AI 호출 단계는 늘리지 않습니다. 전체 검색어 예산은 3개입니다.
- `WorkoutRecommendationPolicy`의 검수된 이름·동의어 묶음으로 같은 운동 계열은 모델 선택 순서의 첫 한 개만 남깁니다. 걷기 속도·자전거 장비/장소·러닝/조깅·일반 근력·스트레칭 변형 등이 해당합니다. 제외한 후보의 시간은 더하지 않으며 최종 본문도 실제 남은 도구 결과의 이름·시간만 사용하도록 안내합니다. 카드·계획은 서버에서 검증하지만 자유 서술 전체의 일치는 프롬프트에 의존합니다.
- 이 초기 수정은 운동 이름·변형 묶음만 사용했습니다. 아래 2026-10-11 보완에서는 걷기와 자전거도 같은 유산소 역할로 구분해 신규 계획 제안의 중복을 더 줄입니다. 모르는 운동을 이름 일부로 추정하지 않으며, 운동 ID·시간·이유·원래 총 시간 검증은 계속 유지합니다.
- 저장된 이전 답변·계획·완료 기록은 소급 필터링·삭제·덮어쓰지 않습니다. 기존 HTTP API와 `presentation` v1은 같고, 앱 재설치나 DB 마이그레이션은 필요하지 않습니다. 새로 생성하는 추천부터 적용됩니다.

서버 검사: 관련 89개와 전체 1,587개 중 1,581개가 통과했습니다. 기존 PostgreSQL 환경 검사 6개 제외, 실패·오류 0개이며 `bootJar` 빌드도 성공했습니다. H2 HTTP 검사에서 걷기 변형 3개가 카드·저장 계획 1개로 정리되고 완료/중복 완료 후 운동 기록도 1건만 생기는 것을 확인했습니다. 실제 OpenAI가 아닌 loopback 제공자 검사에서 일괄 검색·필터 결과 전달·기존 호출 수와 개인정보 경계를 확인했습니다.

개발 서버에 `ai,knowledge` 설정을 유지해 적용했습니다. 임시 포트 사전 검증과 실제 재시작 모두 `ddl-auto=validate`, 카탈로그 가져오기 비활성화로 수행했고 재시작 전후 MySQL 18개 테이블의 전체 건수·해시가 같았습니다. 앱 실행 코드와 APK는 변경하지 않았습니다.

실제 검증 (2026-10-11): 별도 동의를 받은 현재 계정으로 추천 1회를 요청하여 `빠른 걷기 30분`·`실내 자전거 20분` 두 운동을 확인했습니다. 동일 운동 계열 중복 0개, 제거된 변형 추천 표현 0개, 실제 카탈로그 ID·이름 및 시간 범위 검증 성공입니다. 본문의 선택 이름·시간 언급은 제한된 문자열 검사로 확인했으며 모든 향후 답변의 의미적 일치를 보장하지는 않습니다. 서버 감사에서 개인화 경로·새 기록 조회 1회·제공자 호출 4회·재생성 0회를 확인했습니다.

저장 이력 재조회와 실제 Android `ChatPresentationView`의 이름·시간·계획 초대 표시/렌더를 검사했습니다. 자정 이후 새날 미션이 없는 상태여서 전체 앱 재진입은 생략하고 위젯만 렌더했습니다. 검증용 채팅방 1개와 USER/ASSISTANT 메시지 2개만 추가됐으며, 나머지 16개 MySQL 테이블의 전체 건수·해시와 기존 건강 기록·운동 계획이 유지됐습니다. 검사 전에 만료된 세션은 앱의 정상 `HealthGateway.member` 조회/자동 로그인 경로로 갱신했고, 본 검증 중 인증 세션은 변경하지 않았습니다. 초기 토큰 여유 검사에서는 AI 요청 전에 중단됐으며, 세션 준비와 실제 추천 검사 재실행은 각각 통과했습니다. 검사 APK만 업데이트하고 실사용 APK 재설치·앱 데이터 초기화는 하지 않았습니다.

추천만 검사하는 opt-in 경로는 기존 기록 생성 여정과 분리됩니다. 매번 새 동의를 받고 아래 메서드만 실행하며 `liveWorkoutPlan` 인자를 함께 사용하지 않습니다. 불확실한 생성/전송은 자동 재요청하지 않으며, 이미 체크포인트가 있으면 `resumeDiversityVerification=true`로 같은 응답만 다시 검사합니다.

```bash
adb shell am instrument -w -e class 'com.daniel.health.morrow.remote.LiveWorkoutPlanVerificationTest#realRecommendationHasDistinctMovementFamiliesWithoutCreatingPlansOrRecords' -e liveWorkoutDiversity true com.daniel.health.morrow.test/androidx.test.runner.AndroidJUnitRunner
```

토큰 여유가 부족하면 AI 요청 전에 멈춥니다. 이 경우 별도 `restoreExistingSessionWithNormalMemberReadBeforeDiversityVerification` 메서드에 `liveWorkoutDiversityPrepare=true`를 지정해 정상 회원 조회/인증 갱신만 먼저 수행할 수 있습니다. 미션·AI·건강 기록 API는 호출하지 않습니다. 결과는 앱 cache의 `live-workout-diversity-verification.json`에 저장되며, `live-workout-diversity-private-checkpoint.json`에는 개인 기준 자료가 있어 내보내거나 커밋하지 않습니다. 비식별 결과 보고서만 확인하세요.

#### 목표·기록 기반 보완 운동 추천 (2026-10-11)

앞선 실제 추천의 걷기·자전거는 서로 다른 운동군이지만 둘 다 유산소여서 한 회차의 보완 운동으로는 중복됩니다. 새 오늘 운동 제안은 같은 운동군뿐 아니라 `CARDIO`(유산소)·`STRENGTH`(근력)·`MOBILITY`(스트레칭/가동성)·`OTHER`(미분류) 역할도 각각 최대 하나만 남깁니다. AI가 고른 우선순위와 수행 시간은 유지하고 제외한 운동의 시간은 합산하지 않습니다.

- 카탈로그 조회의 내부 도구 결과에 서버가 판정한 `workoutRole`을 제공합니다. 공개 운동 API·채팅 `presentation` v1·Android 실행 코드는 변경하지 않습니다. 플랭크·필라테스 등 정확히 확인한 이름은 근력으로 보정하지만 원본 카탈로그/DB 행은 수정하지 않습니다. 미분류 운동을 근력이나 스트레칭이라고 억지 해석하지 않습니다.
- 개인화된 오늘 제안은 운동 선택 **전에** `getDailyRecord(today)`로 실제 당일 운동명·시간을 확인합니다. 오늘 날짜와 목록 건수·반환/잘림 상태를 검증합니다. 성별·나이·활동량·체중/목표·최근 7일 운동 패턴을 함께 참고하되, 오늘 이미 유산소를 기록했다면 추가 유산소보다 적절한 근력·스트레칭·회복을 우선 고려합니다. 사용자가 추가 유산소를 명시하면 그 선호를 존중합니다.
- 과거/주간 기록을 참고해 오늘 운동을 요청하면 오늘 조회를 추가하고, 기존 요청 기간의 필수 조회도 운동 선택 전에 유지합니다. 일반 개인화 제안은 제공자 4회·필수 기록 조회 1회, 명시적 과거 기록 참조는 제공자 단계 추가 없이 필수 조회 2회입니다. 최종 답변에 필요한 별도 조회는 기존 5회 도구 예산 안에서만 가능합니다. 일반 비개인 추천에는 개인 자료를 전달하지 않습니다.
- 기록이 없다는 사실을 실제 비활동·낮은 식사량으로 단정하지 않습니다. 성별·나이만으로 운동 능력이나 제약을 만들지 않고, 감량 목표만으로 운동을 더 시키지 않습니다. 적합한 운동 하나도 충분하며 최소 개수는 없습니다. 추가 운동이 필요하지 않으면 정상 빈 선택을 `NO_WORKOUT_NEEDED`로 구분해 카드 없이 회복 안내나 필요한 선호 확인 질문을 생성합니다. 잘못된 빈 입력/검증 실패는 이 경로로 위장하지 못합니다. 카탈로그 검색 자체가 실패하거나 비면 기존 검색 실패 안내를 유지합니다.
- 통합 검사에서 발견한 Spring AI 기본 도구 결과의 `[year,month,day]` 날짜 직렬화도 수정했습니다. 회원에 묶인 조회 결과의 날짜를 ISO 문자열로 통일해 오늘 검증과 개인 기록 사실 확인이 실제 DTO에도 적용됩니다. 앱 공용 JSON 설정은 변경하지 않습니다.
- 적용 범위는 새로 생성하는 오늘 계획 제안입니다. 과거 답변·저장 계획·완료 기록을 재분류하거나 삭제하지 않습니다. 보완 운동 선정과 이유는 실제 자료를 제공받은 AI 정책에 의존하며, 최종 자유 서술의 의미적 일치 전체를 서버가 보장하는 것은 아닙니다.

자동 검증: 관련 서버 검사 214개가 모두 통과했고, 전체 1,642개 중 1,636개 통과·기존 PostgreSQL 환경 검사 6개 제외·실패/오류 0개입니다. `bootJar`와 Android 검사 APK 빌드 성공, 에뮬레이터 합성 검사 3개(역할 분류·회복 안내 문자열 검사·기준 자료의 null 보존)도 통과했습니다. H2 HTTP 검사에서 유사 유산소가 포함된 5개 선택이 걷기·스쿼트·스트레칭 3개로 저장/재입장/계획 생성되며, 스쿼트 완료·중복 완료는 운동 기록 1건만 생성했습니다. 실제 사용자 DB에서 이 완료 동작을 실행하지 않았습니다. 기존 걷기·자전거가 함께 저장된 카드와 계획은 그대로 보존됩니다.

개발 서버 적용: 임시 포트에서 스키마 사전 검증 후 기존 환경으로 정상 재시작했습니다. `ddl-auto=validate`와 카탈로그 가져오기 비활성화를 유지했고, 전후 MySQL 18개 테이블의 모든 건수·해시가 동일합니다. 실사용 Android APK 재설치·앱 데이터 초기화·DB 마이그레이션은 하지 않았습니다.

실제 OpenAI 검증: 별도 동의를 받은 현재 계정으로 한 번 추천을 요청해 **근력·스트레칭 역할의 운동 2개**(총 제안 45분)를 확인했습니다. 유산소 중복 없음, 카탈로그의 실제 ID·이름·시간·역할 검증과 저장 이력 재조회, 실제 `ChatPresentationView` 렌더가 통과했습니다. 본문의 선택 이름·시간은 제한된 문자열 검사이며 조언의 의미 전체나 모든 향후 개인화 품질을 보장하는 검사는 아닙니다. 서버 감사는 `PERSONAL_COACHING`, 오늘 `getDailyRecord` 1회, 제공자 4회, 검증 거부/재생성 0회입니다.

실검증에서 채팅방 1개·메시지 2개만 추가됐고, 나머지 MySQL 16개 테이블의 모든 건수·해시가 같습니다. 회원 프로필·전체 식사/체중/운동 기록·오늘의 운동 계획과 인증 세션도 검사 중 유지됐습니다. 검증 전에 만료된 세션만 정상 회원 GET/자동 로그인 경로로 갱신했습니다. 새날 미션을 자동 생성하지 않기 위해 전체 앱 재진입은 생략하고 실제 위젯만 렌더했으므로, 전체 화면 여정을 검사한 것으로 보고하지 않습니다.

실제 검증은 별도 동의를 받은 뒤 아래 opt-in 메서드만 실행합니다. 기존 diversity/운동 기록 생성 여정과 체크포인트는 공유하지 않으며, 검증용 채팅 외 계획·건강 기록을 작성하지 않습니다. 애매한 전송 결과는 재요청하지 않고 `resumeComplementaryVerification=true`로 같은 응답만 재검사합니다.

```bash
adb shell am instrument -w -e class 'com.daniel.health.morrow.remote.LiveWorkoutPlanVerificationTest#realRecommendationHasComplementaryRolesWithoutCreatingPlansOrRecords' -e liveWorkoutComplementary true com.daniel.health.morrow.test/androidx.test.runner.AndroidJUnitRunner
```

앱 cache의 `live-workout-complementary-verification.json`은 비식별 검사 결과이며, `live-workout-complementary-private-checkpoint.json`에는 개인 기준 자료가 있으므로 내보내거나 커밋하지 않습니다. 운동 카드가 없으면 역할 수 0도 허용하고 회복/선호 안내와 계획 생성 권유 없음 여부를 제한된 문자열 검사로 확인합니다. 이 경우 GUI 검증을 성공으로 표기하지 않으며 회복 조언에는 별도 사람의 검토가 필요합니다.

#### 보완 운동 추천의 실제 앱 전체 여정 검증 (2026-10-11)

새 추천부터 계획 생성·완료 체크·운동 자동 기록까지 **현재 로그인된 개발 앱과 실제 서버/OpenAI/MySQL**로 검증했습니다. 건강 목표·초기 설정·식사/운동 기록 전송, 테스트용 운동 기록 1건 추가와 정상 앱 시작의 미션 생성/진행도 갱신에 각각 동의를 받은 뒤 실행했습니다. 가짜 응답이나 테스트용 로그인으로 대체하지 않았으며 실사용 APK의 설치 해시가 현재 빌드와 일치함을 확인했습니다. 실사용 APK 재설치·앱 데이터 초기화·서버 재시작·DB 스키마 변경은 하지 않았습니다.

- 실제 앱 작성창에서 새 추천 전송 → **유산소·근력·스트레칭 역할 3개** 확인. 실제 운동 카탈로그 ID·이름·수행 시간을 검증했고 역할/동작군 중복은 없습니다. 이번 응답의 선택 결과이며 최소 3개를 강제하는 규칙은 아닙니다.
- 실제 운동 카드의 이름·시간 표시 → 계획 생성 확인창 → 오늘의 미션 아래 오늘의 운동 체크리스트 표시. 저장된 모든 항목의 ID·이름·시간·순서를 추천과 대조했습니다.
- 추천/계획 생성 중 운동 기록 추가 0건. 실제 완료 체크한 항목만 운동 기록 **정확히 1건** 생성됐으며 기존 체중·MET·계획 시간으로 독립 계산한 소모량과 일치합니다.
- 같은 완료 API 재요청 후 추가 기록 0건. 오늘 운동 합계와 달력 운동 점 표시가 즉시 갱신되고, 실제 앱을 닫았다 다시 열어도 완료 상태가 복원됩니다. 완료된 테스트 항목만 캡처해 시각 검수했습니다.
- 검증용 대화 1개·메시지 2개·계획 1개·계획 항목 3개·운동 기록 1건을 남겼습니다. 정상 시작으로 AI 미션 세트 1개/항목 5개, 운동 완료 보상 1건과 진행도 재계산 1행도 발생했습니다. 기존 자료를 삭제하거나 테스트 결과를 자동 정리하지 않았습니다.

기존 회원·전체 식사/체중/운동 기록·운동 계획/항목·기존 대화/메시지·카탈로그·완료 미션은 보존됐습니다. 최초의 엄격한 전체 행 해시 비교는 **지난 미완료 미션 2개**의 변경을 검출했습니다. 서버의 정상 날짜 정책(`expirePrevious`)에 따른 `ACTIVE → EXPIRED` 전환임을 확인한 뒤, 현재 행에서 상태만 `ACTIVE`로 투영한 해시가 검사 전 전체 행 해시와 정확히 같은지 읽기 전용으로 검증했습니다. 같은 회원의 과거 미션임도 확인했으며 내용·목표·완료 정보의 변경은 없습니다. 최초 경고 보고서는 그대로 보관하고 이 증명을 포함한 별도 보고서로 18개 테이블 검사를 통과했습니다. 따라서 모든 앱 자료가 바이트 단위로 불변이었다고 보고하지 않습니다.

만료가 가까운 인증은 본 검사 **전에** 정상 회원 GET/자동 갱신으로 같은 계정을 유지했습니다. 그 후 최종 DB 기준을 별도로 저장했고 실검증 중 인증 정보와 DB 인증 행은 변경되지 않았습니다. 기존 검증 체크포인트를 삭제·덮어쓰거나 현재 자료로 재기준화하지 않았습니다.

검사 결과: Android 운동 카드/계획 단위 검사 **29개**, 안전장치 합성 검사 **4개**, 별도 `.e2e` 앱의 실패 복구·중복 방지·재진입 UI 검사 **15개**, 실계정 전체 여정 **1개** 통과. 읽기 전용 행 보존/만료 증명 도구 합성 검사 **14개**도 통과했습니다. debug 검사 APK 및 e2e APK/검사 APK 빌드 성공. 서버 감사에서 새 추천 1회, `PERSONAL_COACHING`, 오늘 `getDailyRecord` 1회, 제공자 4회·검증 거부/재생성 0회를 확인했습니다. 정상 미션 생성의 AI 호출은 별도입니다. 한 개발 계정/에뮬레이터의 검증이며 모든 기기나 운동의 임상적 적합성을 보장하지 않습니다.

이번 실계정 전체 여정은 추천 전용/이전 기록 생성 검사와 분리된 고정 파일 및 opt-in을 사용합니다. 다음 명령은 위 전송·추가 기록·미션 시작 동작에 새로 동의한 경우에만 실행하세요. 기본 검사에서는 이 경로가 생략됩니다.

```sh
adb shell am instrument -w -e class 'com.daniel.health.morrow.remote.LiveWorkoutPlanVerificationTest#realComplementaryRecommendationCreatesChecklistAndOneAutomaticRecordWithoutChangingExistingData' -e liveWorkoutComplementaryPlan true -e allowMissingMissionCreation true com.daniel.health.morrow.test/androidx.test.runner.AndroidJUnitRunner
```

중단한 동일 여정을 재검사할 때만 `resumeComplementaryPlanVerification=true`를 추가합니다. 새 추천을 재전송하거나 불확실한 생성/완료 요청을 자동 반복하지 않습니다. 앱 cache의 `live-workout-complementary-plan-verification.json`은 검사 결과이고, 개인 원본/식별자가 든 `live-workout-complementary-plan-private-checkpoint.json`은 내보내거나 커밋하지 않습니다. 결과·완료 항목 캡처·행 해시와 만료 증명은 Git에서 제외된 `myserver/verification/workout-live/`에만 보관합니다.

### 코치 기록 분석 선택 (2026-10-09)

코치 단축 버튼은 `기록 분석`입니다. 새 채팅에서 코치가 오늘·주간·월간 식사/운동 분석 선택지를 먼저 제시하며, 이 선택 단계에서는 개인 기록을 조회하거나 모델에 분석을 요청하지 않습니다. 선택지와 날짜 범위는 답변과 함께 저장되어 다시 열어도 복원됩니다.

- 오늘은 한국 시간 기준 서버 날짜의 하루, 주간은 이번 주 월요일부터 오늘, 월간은 이번 달 1일부터 오늘입니다. `오늘의 식사/운동 분석`·`주간 식사/운동 분석`·`월간 식사/운동 분석` 카드에 실제 날짜를 표시하고, 선택 후 같은 채팅방에 해당 날짜가 명시된 요청을 보냅니다. 이전에 저장된 선택지는 표시된 날짜 범위를 유지합니다.
- 기존 식사·운동·건강 요약의 기간 조회 API는 이미 존재합니다. 이번 수정은 한국어 주간/월간 요청이 일반 대화로 분류되거나, 식사·운동 중 한 종류만 조회하거나, 모델이 임의의 날짜를 고르는 문제를 보완합니다.
- 분석은 회원과 날짜를 서버에서 제한한 읽기 전용 일별 집계로 식사와 운동을 함께 조회합니다. 월간 원자료가 200건을 넘어도 일별 집계가 잘리지 않으며 모델에는 최대 31일의 집계만 전달합니다. 다른 회원·기간 밖 기록은 포함하지 않고, 기록이 없다는 사실을 실제로 먹거나 운동하지 않았다는 의미로 해석하지 않습니다.
- 기존 영양 게이지·섭취/운동 소모 그래프·채팅 저장·중복 요청·키보드와 질문 위치 동작을 유지합니다. 식사나 운동을 자동 저장하지 않습니다. 새 앱과 서버 적용이 필요하며 이 작업은 운영 서버 재시작·운영 DB 변경을 자동 실행하지 않습니다.

서버 검증: 전체 1,456개 중 1,450개 통과, 기존 PostgreSQL 환경 검사 6개 제외, 실패·오류 0개이며 실행 파일 빌드도 성공했습니다. H2·대체 모델을 이용하여 회원별 범위 집계, 200건 초과 식사/운동, 미기록·부분 영양·관측 0 구분, 선택 카드 저장·재진입·중복 요청·HTTP/SSE를 검사했습니다. 실제 OpenAI 답변 품질과 운영 MySQL 배포는 검증하지 않았습니다.

Android 검증: 단위 검사 552개와 격리 `.e2e` 앱의 최종 화면 검사 38개(선택 여정 9·기존 GUI 7·스크롤 8·키보드 4·코치 홈 10)가 통과했습니다. 실제 화면에서 같은 방 전송·날짜 복원·중복 클릭·다른 방의 늦은 클릭 차단·큰 글꼴을 확인했으며, 정상/큰 글꼴의 카드 이미지를 직접 검수했습니다. 화면 검사는 합성 응답과 별도 메모리 세션을 사용해 실사용 앱 데이터와 운영 서버를 변경하지 않습니다. debug 빌드 성공, lint 오류 0개·기존 경고 13개입니다.

### 기록 분석 실제 적용 및 제공자 요청 수정 (2026-10-10)

사용자의 적용 요청으로 기존 실행 환경을 유지한 채 개발 서버를 재시작하고, 에뮬레이터의 기존 앱에 최신 debug APK를 데이터 삭제 없이 설치했습니다. 실제 MySQL 연결을 확인했고 음식·운동 카탈로그의 재가져오기는 신규 삽입 0건입니다. DB 초기화나 건강 기록 변경 SQL은 수행하지 않았습니다.

실제 주간 분석에서 제공자가 `tool_choice` 매개변수를 거부하는 문제를 재현했습니다. 기간 분석은 서버에서 이미 식사·운동을 집계하고 도구를 제공하지 않으므로, 불필요한 `tool_choice: none`만 제거했습니다. 빈 도구 목록·내부 도구 실행 금지·반환된 도구 호출 거부·단일 제공자 호출 제한은 유지합니다. 오류 진단에는 허용된 오류 종류·HTTP 상태·코드·매개변수만 남기고 원문, 건강 기록, 인증 헤더 및 키는 남기지 않습니다.

서버 전체 검사는 1,469개 중 1,463개 통과, 기존 PostgreSQL 환경 검사 6개 제외, 실패·오류 0개이며 `bootJar`도 성공했습니다. 실제 Spring AI HTTP 직렬화와 오류 비노출을 포함한 관련 검사 35개도 통과했습니다. Android debug 빌드 및 lint 검사도 성공했고 lint는 오류 0개·기존 경고 13개입니다. 변경 없는 Android 단위 검사는 기존 결과를 Gradle의 up-to-date 확인으로 재사용했습니다.

실계정 검사는 기본적으로 생략되는 `LiveRecordAnalysisVerificationTest`를 명시적으로 실행합니다. 서버로 보내는 날짜별 칼로리·탄단지·운동 시간·소모량과 초기 설정 건강 정보가 현재 설정된 OpenAI로 전달될 수 있으므로, 실행 전 해당 데이터와 목적지에 대한 사용자 동의가 필요합니다. 이메일·비밀번호·사용자 인증 토큰은 모델 입력에 포함하지 않습니다.

```sh
# 기존 로그인 상태, 개발 서버 및 Android SDK가 준비되어 있고 외부 AI 전송에 동의한 경우만 실행
cd MorrowAndroid
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.daniel.health.morrow.remote.LiveRecordAnalysisVerificationTest -e liveRecordAnalysis true com.daniel.health.morrow.test/androidx.test.runner.AndroidJUnitRunner
```

검사는 기존 암호화 세션과 Keystore 키를 읽기 전용으로 사용하며 임의 로그인·로그아웃·세션 삭제를 하지 않습니다. GET으로 독립 조회한 기록 합계를 그래프와 대조하고, 저장된 대화 재진입과 같은 요청 ID의 재전송을 검사합니다. 생성하는 서버 데이터는 검증용 채팅방과 메시지뿐이며, 프로필·식사·운동·체중 기록이 변하지 않았는지도 대조합니다. 결과와 숫자 그래픽 캡처는 앱의 로컬 cache에 생성하고 Git에는 등록하지 않습니다. 정상 앱의 회원 정보 캐시 갱신으로 암호문이 재생성되는 것과 로그인 토큰·만료·동의 상태 변경은 별도로 확인합니다.

실계정 검증의 날짜·기록 유무·건수·건강 수치·원본/최종 JSON·숫자 위젯 캡처는 Git에서 제외된 `MorrowAndroid/verification/`에 로컬 보관하며 공개 저장소에는 포함하지 않습니다. 실제 AI 생성과 저장된 응답 재검증을 분리하고, 상세 결과는 로컬 보고서를 기준으로 확인하세요. 검사 코드는 기간·명시된 합계·일별 그래프·하루 영양 게이지를 독립 조회값과 대조하고, 미확인 기록을 0으로 채우지 않았는지 확인합니다. 같은 방의 재진입, 동일 요청 ID의 재전송 및 프로필·건강 기록 보존도 검사합니다.

검사 기준은 무활동을 단정하는 표현과 그 단정을 부정하는 문장을 구분하고, 정상 캐시 재암호화를 인증 변경으로 오인하지 않도록 보완했습니다. 최초 판정은 최종 로컬 보고에도 보존합니다. 정상 앱의 토큰 갱신 이후 기존 성공한 방·요청 ID·답변만 사용하는 `resumeVerification=true` 모드는 새 방·새 질문·실패 답변 재시도를 금지하며, 추가 모델 생성 없이 저장된 결과를 재검증합니다.

### 채팅 영양 그래픽 (2026-10-09)

새 답변의 선택적 `presentation` v1을 서버가 생성하고 텍스트와 함께 저장합니다. 과거 답변에 그래픽을 소급 생성하지 않으며, 미지원·손상된 그래픽은 텍스트로 표시합니다.

- 일일 섭취: 열량과 가로 세 칸 탄수화물·단백질·지방 게이지, 작은 회색 하루 목표. 목표는 기존 앱 계획의 열량 배분 50%/20%/30%이며 의학적 권장량이 아닙니다.
- 기간 분석: 조회한 날짜 범위의 섭취·운동 소모 막대, 목표선, 영양소 전환. 최대 31일을 표시하고 미기록·미확인 값은 0으로 채우지 않습니다. 부분 반환된 조회를 완전한 합계로 표시하지 않습니다.
- 식단 추천: 실제 음식 카탈로그에서 제공된 ID·분량만 선택해 최대 세 개 카드를 구성합니다. 모델이 작성한 영양 숫자나 답변의 숫자를 추출하지 않습니다. 오늘 날짜를 기준으로 기존 섭취와 식사 추가분을 분리해 식사 후 예상량을 표시합니다. 과거 기록을 조회했더라도 다른 날짜의 섭취량을 오늘 카드에 합치지 않으며, 미확인 영양값은 `—`로 남깁니다.
- 카드의 기록 버튼은 최신 음식 정보를 다시 조회해 기존 편집 화면을 엽니다. 실제 섭취량·날짜·식사 시간을 사용자가 확인하고 저장해야 하며 자동 기록하지 않습니다. 단위가 바뀌면 과거 분량을 새 단위로 임의 해석하지 않습니다.
- 재진입·상태 조회·중복 요청·재시도에서는 최초 저장된 그래픽과 목표를 그대로 복원합니다. 이전 카드의 음식 이름·순서·분량은 같은 방의 후속 질문에 제한된 과거 데이터로 전달하며, 현재 기록은 여전히 해당 회원의 도구로 새로 조회합니다.

모델 연결은 기존 비공개 기록 분류·읽기 전용 도구 제한을 유지하며, [공식 함수 호출 방식](https://developers.openai.com/api/docs/guides/function-calling)으로 검증 가능한 메뉴 참조를 선택합니다. 카탈로그에 적절한 음식이 없거나 카드 선택이 불가능하면 텍스트 답변을 유지합니다. 이 기능은 기존 모델을 변경하지 않습니다.

배포에는 새 Android 빌드와 새 서버가 필요합니다. `chat_messages.presentation_json` nullable TEXT 열만 추가하며 기존 회원·기록은 변경하지 않습니다. 운영자의 명시적인 배포 절차에서 [MySQL 스키마 안내](myserver/sql/chat_nutrition_presentation.mysql.sql) 또는 [PostgreSQL 스키마 안내](myserver/sql/chat_nutrition_presentation.postgresql.sql)를 확인하세요. `ddl-auto=validate`는 열 추가 후 서버를 시작해야 하고, 현재 개발 설정의 `update`는 사용자가 새 서버를 시작할 때 열을 추가할 수 있습니다. 이 구현 작업은 실행 중 서버를 재시작하거나 운영 DB에 SQL을 적용하지 않습니다. 이전 버전으로 돌아갈 때에는 nullable 열을 삭제하지 않고 유지합니다.

검증: 서버 전체 1,428개 중 1,422개 통과, 별도 PostgreSQL 환경이 필요한 기존 검사 6개 제외. Android 단위 538개와 격리 기기 검사 23개가 통과했고 서버 실행 파일·debug APK 빌드도 성공했습니다. Android lint는 오류 0개·기존 경고 13개이며 신규 UI 경고는 없습니다. 서버 검사는 H2와 대체 모델 응답으로 실제 HTTP→회원별 기록 조회→음식 선택→영양 계산→저장·재조회 및 다른 회원 차단을 검사합니다. 기기 검사는 별도 `.e2e` 앱과 로컬 응답을 사용하여 가로 게이지·카드 넘기기·날짜 선택·큰 글꼴·명시적 식사 저장·기존 키보드 동작·질문 상단 정렬을 확인합니다. 실제 OpenAI 응답 품질·운영 MySQL 적용·실제 사용자 계정의 종단간 배포 검증은 수행하지 않았으며 운영 앱 데이터와 실행 중인 서버를 변경하지 않았습니다.

### 음식·운동 데이터는 별도 준비

사용자가 제공한 두 CSV의 재배포 권한을 확인하지 못해 Git에서 제외합니다. 데이터가 필요한 운영자는 권한을 확인한 자료를 아래 로컬 경로에 준비해야 합니다. 실제 로컬 자료는 삭제하거나 변경하지 않습니다.

- `myserver/src/main/resources/data/food-master-v1.csv`
- `myserver/src/main/resources/data/exercise-master-v1.csv`

Importer는 기존 데이터 형식·행 수·ID 계약을 검사하므로 임의의 다른 CSV로 대체하지 마세요. 원본 없이 서버 구조를 확인할 때는 자동 가져오기를 명시적으로 끕니다.

```sh
cd myserver
./gradlew bootRun --args='--food-master.import.enabled=false --exercise-master.import.enabled=false'
```

별도 DB/서명 환경 설정은 이 경우에도 필요합니다. 가져오기를 끄면 음식·운동 목록은 비어 있을 수 있으며 예시 데이터로 채우지 않습니다. 원본 CSV가 필요한 검사만 해당 파일이 없을 때 건너뛰고, 합성 CSV의 가져오기·중복 방지 검사는 실행합니다.

### 음식 단위·중복 검수

`myserver/food-data/audit.mjs`는 원본 CSV와 선택적으로 제공한 DB 스냅샷 JSON을 읽는 독립 검수 도구입니다. DB·서버·Google·AI에 연결하지 않으며 원본, 음식 ID, 기존 식사 기록을 변경하지 않습니다. Node.js 18 이상에서 별도 패키지 설치 없이 실행할 수 있습니다.

```sh
cd myserver
node food-data/audit.mjs
node food-data/audit.mjs --source src/main/resources/data/food-master-v1.csv --db-snapshot food-data/local/db-snapshot.json --out food-data/local/review.json
node --test food-data/audit-core.test.mjs food-data/audit.test.mjs
```

첫 명령은 집계만 출력합니다. 두 번째 명령은 별도로 읽기 전용으로 추출한 JSON이 있을 때 사용하며 새 보고서를 생성합니다. 기존 보고서와 입력 파일은 덮어쓰지 않습니다. DB 추출이나 실제 정정 기능은 포함하지 않습니다. CSV, 스냅샷, 검수표 등 실제 자료는 `myserver/food-data/local/` 아래 로컬에 보관하고 Git에 등록하지 않습니다.

검수 규칙 `food-review-2026-10-06-v1`은 다음과 같습니다.

- 단위: 고형 음식명과 `ml` 표기, 또는 여러 고형 음식명이 포함된 연속 `ml` 구간을 확인 대상으로 표시합니다. 오류 확정 규칙이 아니며 `ml`을 `g`로 자동 변환하지 않습니다.
- 중복: 원본 14열이 완전히 같은 항목만 검색 대표화 검토 후보로 분류합니다. 식품코드·업체·자료 기준일이 누락된 현재 CSV만으로 동일 제품을 확정하거나 기존 ID를 삭제하지 않습니다.
- 동명: NFC·공백 제거·대소문자 정규화 이름이 같아도 단위·분량·영양값이 다르면 구분을 유지합니다. 누락 영양값은 `null`로 보존합니다.
- DB 대조: `food-db-v1`의 원본 행 키, 실제 ID, 이름·검색명·기준량·단위·분량·저장 영양값과 음식별 기록 참조 건수를 비교합니다. 다른 자료셋은 별도로 집계하고 중복 키·미일치·고아 참조를 보고합니다. 실행 중 앱/서버가 같은 DB를 사용하는지는 별도 확인이 필요합니다.

이유 플래그는 겹칠 수 있고, 검토 분류는 보류 → 통합 후보 → 구분 유지 → 유지 순으로 한 번만 집계합니다. 반복 초과 행은 각 동일값 그룹에서 대표 1행을 뺀 수입니다. `유지`는 이번 규칙에 조치 후보가 없다는 뜻이지 품질 승인을 의미하지 않습니다. 원본 해시와 적용 전 근거를 남기며, 검수표 승인 후에도 기존 기록의 단위·영양 스냅샷을 재계산하지 않는 별도 변경 절차가 필요합니다.

단위 정정에는 식품코드·업체·출처·기준일을 갖춘 원자료 대조가 필요합니다. [공식 표준 데이터](https://www.data.go.kr/data/15100064/standard.do)에도 고형 음식의 `100ml` 표기 사례가 있어 현재 로컬 자료의 원인이나 올바른 단위를 이름만으로 단정하지 않습니다. [식약처 API 안내](https://www.data.go.kr/data/15127578/openapi.do)의 식별·출처 필드를 확인하되, 실제 API 사용에는 별도 권한과 이용 조건 검토가 필요합니다.

### 검수 단위 표기와 검색 대표화 적용 (2026-10-07)

사용자 승인에 따라 별도 정정표 `myserver/src/main/resources/data/food-catalog-review-v1.json`을 연결했습니다. 버전은 `food-catalog-2026-10-07-v1`이며 **공식 수정본이 아닌 앱 자체 검수**(`APPLICATION_REVIEWED_NOT_OFFICIAL`)입니다. 원본 CSV·FoodMaster 값·ID·과거 FoodRecord를 수정하거나 ml를 g로 물리적으로 환산하지 않습니다. 기준량과 영양 수치는 그대로 두고 검수한 고형 음식의 서비스 단위 표기만 바꿉니다.

- 단위 검토 대상 3,140행 중 2,144행(889개 이름)을 g 표기 대상으로 지정했습니다. 국·음료·분량이 모호한 누룽지 등 996행은 ml를 유지합니다. 현재 자료에서 ml인 햄버거 7행도 정정 대상입니다.
- 원본 14열이 완전히 같은 반복 초과 631행만 검색 대표화 대상으로 등록했습니다. 현재 검색 가능한 620행은 대표화하고, 영양정보가 불완전한 11행은 대표화하지 않습니다(원래 검색 대상에서도 제외). 동일 이름이라도 분량·영양·단위가 다르면 구분을 유지합니다. ID를 삭제하거나 대표 ID로 치환하지 않아 직접 조회와 기존 기록 참조는 유지됩니다.
- 런타임은 이름으로 단위를 추론하지 않습니다. 지정한 자료셋·원본 행과 저장된 12개 값의 SHA-256 지문이 모두 일치할 때만 적용합니다. 값이 바뀌었거나 대표가 없거나 불완전하면 원래 단위와 검색 항목을 유지합니다. 잘못된 정정표 구조는 시작 오류로 보고합니다.
- 검색 한 번은 고정된 중복 검수 행 1,125개에 대한 읽기와 검색 결과 읽기의 최대 2회 쿼리를 사용합니다. 제외 조건을 LIMIT 전에 적용해 최대 20개 결과를 채우며 전체 카탈로그 조회나 결과별 추가 조회는 하지 않습니다.

기존 API 주소는 유지합니다. FoodMaster 응답에는 원단위 `sourceBaseUnit`, 정정 여부 `unitCorrected`, 적용 버전 `unitPolicyVersion`을 추가합니다. 새 기록과 명시적으로 다시 선택한 음식은 유효 단위를 FoodRecord 스냅샷에 저장합니다. 기존 기록의 같은 음식을 날짜·식사 시간만 수정하면 저장된 단위·영양값이 보존되고, 양을 바꾸면 저장된 영양값을 비례 계산합니다. 현재 카탈로그로 새로 계산하려면 수정 요청에 `useCurrentMaster=true`를 명시해야 합니다. 새 앱은 이를 확인창에서 승인한 경우에만 보냅니다. 후속 Android 수정은 내부 단위 보정 문구를 화면에서 제거하고, 신규 선택의 섭취량을 이미 제공되는 기본 중량 `servingWeight`로 채웁니다. 이 기본량은 영양 기준량 `baseAmount`와 구분하며 같은 현재 음식에 입력한 양과 기존 기록의 초기 양은 유지합니다. 섭취량별 영양 미리보기는 이번 식사와 하루 앱 계획 목표를 가로 게이지로 비교하며, 누적 섭취량이나 의학적 권장량으로 표시하지 않습니다. [표시 기준과 검증 범위](MorrowAndroid/README.md#섭취량별-영양-미리보기)를 확인하세요. 홈은 별도로 탄단지를 가로 세 칸에 배치하고, 오늘의 누적 섭취량 옆에 작은 회색 목표량과 짧은 막대 게이지를 표시하며 같은 목표 계산을 공유합니다. [홈 표시 기준](MorrowAndroid/README.md#홈--하루-탄단지-목표와-게이지)을 확인하세요. 후속 UI 변경 자체는 서버·DB 수정 없이 적용됩니다.

기능을 끄려면 실행 환경에 `FOOD_MASTER_REVIEW_ENABLED=false` 또는 `food-master.review.enabled=false`를 설정하고 사용자가 서버를 재시작합니다. 이 설정은 단위 정정과 검색 대표화를 끄지만 저장된 기록을 되돌리거나 재계산하지 않습니다. DB 마이그레이션·원본 재가져오기는 필요하지 않습니다. 새 정정표를 적용하려면 서버를 새 코드로 재시작하고 Android도 최신 버전으로 실행하세요. 이번 작업에서 실행 중인 서버·실제 MySQL·실사용 앱은 자동 변경하지 않았습니다.

최종 서버 검사: 1,078개 통과·PostgreSQL 의존 6개 건너뜀(총 1,084개), 실패·오류 0개입니다. H2 HTTP 검사로 정정된 검색 응답·새 기록의 g 저장·과거 ml 스냅샷 보존·명시적 현재 기준 변경과 검색 LIMIT 전 대표화를 확인했습니다. 별도 오프라인 검사에서는 이전에 읽기 전용으로 확보한 실제 DB 스냅샷 19,495행에 Java 정책을 적용해 정정 2,144개·중복 연결 631개 지문 일치·검색 가능 중복 620개 대표화·원자료 값 불변을 확인했습니다. 원본 CSV 해시는 `6a5b89650e914b87a0ffb837f3750fb952ac6f5ae29f15f7f062219fa9340f02`로 유지됩니다. 동일 입력 재생성에서도 정정표 파일 해시 `5975ae3a5242326b705b87b4a821445d642a8b216a01cfb71b9d2af21cd41569`가 유지됐습니다. 검수 도구 26개 검사도 통과했습니다. 실행 중 앱·실제 MySQL에서 변경 후 저장까지 수행한 결과와는 구분합니다. Android 검사 범위와 화면 동작은 [앱 안내](MorrowAndroid/README.md#식사-검색--기존-기록-보존)를 확인하세요.

### 운동 체중 기준 보완 (2026-10-08)

검색 운동의 미리보기·생성·수정은 당일 또는 가장 최근 과거 체중을 우선 사용하고, 이전 기록이 없으면 운동일 이후부터 서버의 실제 오늘까지 가장 이른 체중을 사용합니다. 초기 설정 체중도 일반 체중 기록으로 저장되므로 별도 회원 필드나 목표 체중으로 대체하지 않습니다. 사용할 체중이 없을 때만 전용 422 `EXERCISE_WEIGHT_REQUIRED`와 Android의 같은 날짜 `체중 기록하기` 동작으로 복구합니다. 기존 운동·입력 시간은 보존하며 실제 확인·저장 없이 체중을 생성하지 않습니다. 미리보기에는 체중 측정일·사용 기준을 추가하고 과거 저장 운동의 계산 스냅샷은 유지합니다. DB 스키마 변경 없이 적용되며 서버·앱을 새 코드로 다시 실행해야 합니다. [정책과 검증 범위](MorrowAndroid/README.md#운동--체중-기록이-없는-날짜의-계산과-입력-복구)를 확인하세요.

### 주변 식당과 검증 범위

확인 메뉴의 1차 자료 구축은 브랜드 공통 메뉴와 지점 연결을 분리한 JSON 카탈로그로 진행합니다. 실제 원문 검수 초안은 사용 조건 검토와 지점 연결이 완료되기 전까지 로컬에만 보관합니다. 현재 MySQL 변경·실행 중 서버 재시작·자료 자동 활성화는 하지 않습니다. [자료 구조와 독립 검증 방법](myserver/dining/README.md)을 확인하세요. 공개 예제는 실제 식당이 아닌 합성 자료이며 운영 서버에서 사용하지 않습니다.

새 앱0.6.2는 화면 안의 한 줄 반경 바, 좌우 카드 탐색, 평점·리뷰 수, 사용자가 요청한 사진, 목표·오늘/최근 기록을 참고한 추천 이유를 제공합니다. 반경은100m·300m·500m·1km·1.5km·3km·5km 중 선택하며 기본값은1.5km입니다. 메뉴는 공식 출처의 사용 검토·해당 지점·확인일/유효기간이 검수된 자료만 표시합니다. 분량 미공개 자료는 그 상태를 표시하고 한 끼 열량 비교에서 제외합니다. 운영 메뉴 카탈로그는 기본0건이며 Google Places 결과로 메뉴나 영양값을 생성하지 않습니다. 평점·사진·업종을 건강 적합성 근거로 사용하지 않습니다.

검색 결과는 지도와 스와이프 카드를 한 화면에서 표시합니다. 별도의 ‘지도/카드’ 페이지나 전환 탭은 없으며, 카드를 한 장씩 좌우로 넘기거나 지도 마커를 선택하면 같은 식당 선택이 반영됩니다. 지도 미설정·로딩 실패 때도 카드는 이용할 수 있습니다. 반경 바를 움직이는 동안은 값만 미리 표시하고 손을 놓을 때 한 번 반영합니다. 위치 동의 전에는 선택값만 변경하며, 동의 후에는 변경한 반경으로 현재 위치를 다시 확인해 검색합니다. 취소·세로 스크롤·같은 값 선택·검색 중 조작은 새 검색을 만들지 않습니다. 키보드와 TalkBack으로도 선택할 수 있습니다. 0.6.2 변경은 서버/API 수정이 없으며 위치 동의·검색 비용·사진 정책은 그대로입니다.

0.6.2 반경 바의 최종 검증은 Android 단위155개·격리 화면25개 모두 통과입니다(실패·오류·skip0). debug/e2e/검사 APK 빌드와 lint도 성공했고 lint 오류0·기존 경고13건이며 새 경고는 없습니다. 기존 데이터와 위치 권한을 유지하며0.6.2-radius-bar/코드10으로 덮어 설치했습니다. 격리 합성 화면과 위치 권한 절차를 확인했으며 실제GPS·서버/Google/AI 호출·사용자MySQL은 사용하지 않았습니다. 실제 지도 타일·식당 검색은 이번0.6.2에서 다시 검사하지 않았습니다.

앞선0.6.1 지도·카드 통합 후 Android 단위155개와 격리 화면18개가 모두 통과했습니다. 별도 동의형 debug 지도 검사1개에서는 합성 좌표로 실제 Google 타일 로딩, 카드와 마커 선택 공유, 복귀·회전 후 선택 유지를 확인했습니다. 실제 GPS·식당 검색200·메뉴 공급·Google 사진 조회를 검증한 결과는 아닙니다. 당시 debug APK 빌드와 lint도 성공했고 lint 오류0·기존 경고13건입니다.

앞선0.6.0 식당 기능의 로컬 검증은 Android 단위154개, 서버 관련82개, 격리 기기 화면10개 통과입니다. 실제 Google 검색·사진200, 실제 메뉴 공급, 전체 서비스 배포 검증과 구분합니다. 원본 로그·스크린샷은 개인정보 보호를 위해 로컬에만 유지합니다. 자동 단위 검사는 다음과 같이 실행합니다.

2026-10-03 Git 등록 대상만 별도로 복사한 환경에서도 Android APK 빌드와 단위154개가 통과했습니다. Android lint는 오류0건·경고12건입니다. 서버 전체944개 중936개가 통과했고, 별도 PostgreSQL이 필요한6개와 제외된 원본 CSV를 사용하는2개는 건너뛰었습니다. 합성 CSV 가져오기·중복 방지 검사는 통과했으며 실제 MySQL이나 실행 중인 앱의 데이터는 사용하지 않았습니다.

```sh
cd MorrowAndroid
./gradlew :app:testDebugUnitTest :app:lintDebug
```

```sh
cd myserver
./gradlew test
```

### 제3자 자료와 라이선스

프로젝트 자체 코드는 기존 MIT License를 유지합니다. 포함된 정부 건강 텍스트와 테스트 발췌문은 MIT로 다시 라이선스하지 않으며 [출처·재사용 조건 대장](myserver/knowledge/SOURCES.md)의 원출처 조건을 유지합니다. HHS/ODPHP 출처 표시와 비후원 조건, Crown copyright2018 및 Open Government Licence v3.0 조건을 보존하세요. 해당 기관의 승인·후원을 의미하지 않습니다. 원본 PDF·추출 전체 문서·벡터 캐시·권한 검토 보류 자료는 등록하지 않습니다.

---

사용자의 **식단·운동·체중 기록을 통합 관리**하고, 실제 기록과 공식 건강 지식을 활용해 AI 코칭을 제공하는 Android 기반 건강 관리 서비스입니다.

단순 기록 기능에 그치지 않고, 사용자의 행동을 기록하고 이해한 뒤 AI 피드백과 보상 구조로 다시 행동을 이어가도록 만드는 것을 목표로 개발했습니다.

> **건강 기록 → 통계/요약 → AI 코칭 → 공식 건강 지식 검색 → 행동 지속**

---

## 바로가기
[1. 프로젝트 소개](#project-intro)  
[2. 주요 기능](#main-features)  
[3. 개발 환경 & 기술 스택](#tech-stack)  
[4. 프로젝트 아키텍처](#architecture)  
[5. 핵심 구현 포인트](#implementation)  
[6. 검증 현황](#verification)  
[7. 현재 한계](#limitations)  

---

<a id="project-intro"></a>

## 1. 프로젝트 소개

기존 건강 기록 서비스는 기록 자체에 기능이 집중되어 있어, 사용자가 기록한 데이터를 이후 행동으로 연결하기 어렵다는 점에 주목했습니다.

이 프로젝트는 사용자가 입력한 식단, 운동, 체중 기록을 서버에서 통합 관리하고, 이를 AI가 읽어 최근 상태를 요약하거나 질문에 답할 수 있도록 구성했습니다. 또한 건강 행동을 꾸준히 이어갈 수 있도록 XP, Level, Streak, Achievement를 적용했습니다.

AI 기능은 두 종류의 데이터를 구분해 사용합니다.

- **개인 건강 데이터**: MySQL에 저장된 사용자의 식단, 운동, 체중 기록
- **공개 건강 지식**: PostgreSQL + pgvector에 저장된 공식 건강 문서

개인 기록을 벡터 DB에 저장하거나 Embedding 입력으로 사용하지 않고, 개인 데이터와 공개 지식을 분리해 처리합니다.

### 핵심 특징

- Android ↔ Spring Boot ↔ MySQL 기반 End-to-End 건강 기록 서비스
- 식단·운동·체중 CRUD 및 통계
- AI 건강 브리핑 및 대화형 AI Coach
- 사용자 건강 기록을 조회하는 Tool Calling
- 음식 사진 인식 후 FoodMaster 기반 검증 및 기록
- XP / Level / Streak / Achievement 기반 Gamification
- 공식 건강 문서 기반 RAG
- AI 응답의 Evidence / Source / 숫자 Claim 검증
- JWT 기반 인증 및 회원별 데이터 접근 제어

---

<a id="main-features"></a>

## 2. 주요 기능

### 2.1 건강 기록 관리

#### 식단

- 날짜별 식사 기록
- FoodMaster 기반 음식 검색
- 섭취량에 따른 영양 정보 비례 계산
- 기록 당시 영양 정보를 Snapshot으로 저장

#### 운동

- ExerciseMaster 기반 운동 기록
- 운동 시간 관리
- MET 기반 소모 칼로리 계산
- 기록 당시 체중을 기준으로 계산 결과 저장

#### 체중

- 날짜별 체중 기록
- 동일 날짜 Upsert
- 이전 기록 대비 변화 확인
- 초기 프로필 체중과 기록 연동

#### 통계

- 날짜별 식단·운동·체중 통합 조회
- 캘린더 기록 여부 표시
- 최근 영양 섭취 평균
- 체중 변화 흐름
- 운동량 및 소모 칼로리 확인

---

### 2.2 음식 사진 인식

음식 사진에서 영양 정보를 AI가 직접 생성하지 않고, 실제 FoodMaster 데이터와 연결해 기록합니다.

```text
음식 사진
→ Vision 모델이 음식명 추정
→ FoodMaster 후보 검색
→ 사용자가 후보 및 섭취량 확인
→ 서버에서 영양 정보 계산
→ FoodRecord 저장
```

주요 원칙:

- Vision 모델은 음식 식별에 집중
- kcal / 탄수화물 / 단백질 / 지방 값을 AI가 임의 생성하지 않음
- 실제 FoodMaster 후보를 사용자에게 제시
- 사용자가 확인한 데이터만 최종 기록
- 원본 이미지는 서버에 장기 저장하지 않음

#### 한국어 음식명 매칭 보완 (2026-10-14)

사진 분석 지침과 구조화 응답의 음식명 설명에 한국어 일반명을 명시합니다. 앱에 표시하는 `detectedName`과 FoodMaster 검색어는 같은 검증된 한국어 이름을 사용합니다. 음식 후보 선택 후 수동 검색에도 해당 이름이 전달되므로 Android 응답 형식이나 검색 API를 바꾸지 않습니다.

서버는 한국어 이름의 공백·유니코드를 정리하고, `hamburger → 햄버거`, `fried rice → 볶음밥`처럼 제한된 정확 일치 영어 별칭만 보정합니다. `chicken`, `hamburger steak` 같은 미지원·수식된 영어명을 부분 매칭하거나 임의 음식으로 바꾸지 않습니다. `햄버거 (hamburger)`, `Hamburger 햄버거` 같은 영어 번역 병기도 거절하되 `BLT샌드위치` 같은 약어와 한국어 괄호 설명은 유지합니다. 지원하지 않는 비한국어 이름이 포함되면 기존 502 분석 오류로 전체 결과를 거절하며, 일부 음식을 조용히 누락하지 않습니다. 한국어 이름이어도 DB 후보가 없으면 기존 수동 검색·선택 절차를 유지합니다. 인식 확신도와 사용자 확인, 실제 DB 영양정보만 사용하는 정책은 변경하지 않습니다.

관련 자동 검사 91건이 통과했습니다. 합성 이미지·모의 분석·격리 H2 데이터로 한국어 응답, 실제 후보 ID·기본 중량, 낮은 확신도 유지, 별칭 중복, 영어 병기의 DB 조회 전 차단, 한국어 미매칭의 수동 선택 유지와 기존 기록 보존을 확인했습니다. 서버 배포 파일 빌드도 성공했으며, 실제 사용자 사진의 OpenAI 인식 정확도·운영 MySQL 연동은 이번 검사에 포함하지 않았습니다.

이 보완은 서버 코드·지침 변경이므로 실행 중인 개발 서버에는 재시작 후 적용됩니다. 앱 재설치·새 API·DB 변경은 필요하지 않으며 서버를 자동으로 재시작하지 않습니다. 한국어 지침과 예시를 명확히 하고 구조화 출력 이후에도 별도 검증하는 방식은 [OpenAI 구조화 출력 문서](https://developers.openai.com/api/docs/guides/structured-outputs?api-mode=chat)를 참고했습니다.

---

### 2.3 AI 건강 브리핑

최근 식단, 운동, 체중 데이터를 기반으로 AI가 건강 상태를 요약합니다.

주요 분석 정보:

- 최근 체중 변화
- 최근 영양 섭취
- 최근 운동 기록
- 최근 7일과 이전 기간 비교
- 식사 및 운동 패턴

응답은 전체 요약, 체중, 영양, 운동, 데이터 부족 안내 등으로 구분해 제공합니다.

---

### 2.4 AI Coach Chat

건강 기록을 기반으로 AI Coach와 대화할 수 있습니다.

- 대화 저장
- 최근 대화 Context 유지
- Cursor 기반 이전 대화 조회
- `clientRequestId` 기반 중복 요청 방지
- `PENDING / SUCCEEDED / FAILED` 상태 관리
- SSE 기반 응답
- 연결 종료 후에도 서버에서 결과 저장
- Android 임시 메시지와 서버 결과 동기화

---

### 2.5 Health Tool Calling

AI가 필요한 경우 사용자의 실제 기록을 읽을 수 있습니다.

지원 범위:

- 체중 기록 조회
- 식단 기록 조회
- 운동 기록 조회
- 일별 기록 조회
- 건강 요약 조회

사용자의 memberId를 AI가 임의로 지정하지 않고, 인증된 회원 Context에서 서버가 바인딩합니다.

또한 앱에 기록이 없다는 사실을 실제 생활에서 해당 행동을 하지 않았다는 의미로 단정하지 않도록 구분합니다.

---

### 2.6 Gamification

건강 결과 자체가 아니라 **기록하고 행동을 지속하는 과정**을 보상합니다.

- XP
- Level
- Current Streak
- Longest Streak
- Achievement
- Reward Event

하루 첫 식단, 운동, 체중 기록 등에 대해 서버에서 중복 여부를 확인한 뒤 보상을 지급합니다.

삭제한 기록을 다시 추가해 XP를 반복 획득하거나 동일 보상이 중복 지급되지 않도록 서버에서 관리합니다.

---

### 2.7 AI Coach Home

Home 화면에서 AI Coach와 현재 진행 상태를 함께 확인할 수 있습니다.

- Coach Hero
- Level / XP
- Current Streak / Longest Streak
- 캐릭터 상태 변화
- AI Chat 진입
- 오늘의 기록
- AI 건강 브리핑 진입

Home 진입만으로 AI Provider를 자동 호출하지 않고, 필요한 동작에서만 AI 기능을 사용합니다.

---

### 2.8 Health Knowledge RAG

공식 건강 기준이나 근거가 필요한 질문에는 공개 건강 지식을 검색합니다.

현재 Knowledge Base:

- **Physical Activity Guidelines for Americans, 2nd edition**
- **The Eatwell Guide**

```text
사용자 질문
→ 공개 건강 개념 추출
→ OpenAI Embedding
→ PostgreSQL + pgvector
→ 관련 Section 검색
→ 근거 검증
→ AI 답변
```

개인의 체중, 식단, 운동 기록은 Knowledge DB나 Embedding 입력에 포함하지 않습니다.

---

### 2.9 Grounded AI Response

RAG 검색 결과를 단순히 Prompt에 넣는 방식이 아니라, 최종 응답 전에 서버에서 근거를 검증합니다.

- Evidence ID
- Source / Section 검증
- Reviewed Knowledge Candidate
- 숫자 및 단위 Claim 검증
- 존재하지 않는 Evidence ID 거절
- 근거 없는 공식 수치 생성 제한
- Knowledge 검색 실패 시 모델 기억으로 공식 기준을 임의 보완하지 않는 Fail-Closed

예를 들어 공식 문서에서 특정 기준을 확인할 수 없다면, 다른 운동 권장량을 임의로 가져와 답하지 않도록 제한합니다.

---

### 2.10 인증 및 접근 제어

- Spring Security
- JWT Access Token / Refresh Token
- Refresh Token Rotation
- BCrypt 비밀번호 저장
- 회원별 데이터 Ownership 검증
- Android 암호화 Token Storage
- SSE 인증 처리

---

<a id="tech-stack"></a>

## 3. 개발 환경 & 기술 스택

### Backend

| 구분 | 기술 |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot |
| ORM | Spring Data JPA |
| Dynamic Query | QueryDSL |
| Security | Spring Security, JWT |
| AI | Spring AI, OpenAI |
| Main Database | MySQL |
| Knowledge Database | PostgreSQL |
| Vector Search | pgvector |
| API | REST API |
| Streaming | SSE |

### Android

| 구분 | 기술 |
|---|---|
| Language | Java |
| UI | XML, Material Components |
| Network | Retrofit, OkHttp |
| State | ViewModel |
| Streaming | OkHttp SSE |
| Token Storage | Encrypted Storage |

### AI / Data

| 구분 | 기술 |
|---|---|
| Chat | OpenAI Chat Model |
| Embedding | OpenAI Embedding |
| RAG | Spring AI + PostgreSQL + pgvector |
| Vision | OpenAI Vision |
| Food Data | FoodMaster |
| Exercise Data | ExerciseMaster |

### Development / Test

| 구분 | 환경 |
|---|---|
| Build | Gradle |
| Mobile Test | Android Emulator |
| Backend Test | Spring Test / Integration Test |
| Database Verification | MySQL, PostgreSQL |
| RAG Evaluation | TUNING / HOLDOUT Dataset |

---

<a id="architecture"></a>

## 4. 프로젝트 아키텍처

```mermaid
%%{init: {"flowchart": {"curve": "linear", "nodeSpacing": 35, "rankSpacing": 55}}}%%
flowchart LR

    subgraph CLIENT["Android Client"]
        direction TB
        USER["User"]
        APP["Android App<br/>Java · XML"]
        USER --> APP
    end

    subgraph BACKEND["Spring Boot Backend"]
        direction TB
        SECURITY["Spring Security<br/>JWT Access / Refresh"]
        API["REST API"]
        CHAT["AI Coach Chat"]
        HEALTH["Health Domain"]
        GAME["Gamification"]

        SECURITY --> API
        API --> HEALTH
        API --> CHAT
        HEALTH --> GAME
    end

    subgraph SERVICE["Health Services"]
        direction TB
        FOOD["Food<br/>FoodMaster"]
        EXERCISE["Exercise<br/>ExerciseMaster"]
        WEIGHT["Weight"]
        STATS["Daily Record<br/>Statistics"]
        TOOLS["Health Tool Calling"]
    end

    subgraph AI_LAYER["AI / RAG"]
        direction TB
        OPENAI["Spring AI / OpenAI"]
        VISION["Vision<br/>Food Recognition"]
        RETRIEVER["Health Knowledge Retriever"]
        EMBEDDING["OpenAI Embedding"]
        VALIDATOR["Grounding Validator"]

        RETRIEVER --> EMBEDDING
        RETRIEVER --> VALIDATOR
    end

    subgraph DATA["Data Layer"]
        direction TB
        MYSQL[("MySQL<br/>User Health Data")]
        PG[("PostgreSQL + pgvector<br/>Public Health Knowledge")]
    end

    APP -->|"REST"| SECURITY
    APP -->|"SSE"| CHAT
    APP -->|"Food Photo"| VISION

    HEALTH --> FOOD
    HEALTH --> EXERCISE
    HEALTH --> WEIGHT
    HEALTH --> STATS

    FOOD --> MYSQL
    EXERCISE --> MYSQL
    WEIGHT --> MYSQL
    STATS --> MYSQL
    GAME --> MYSQL

    CHAT --> TOOLS
    TOOLS --> MYSQL

    CHAT --> OPENAI
    CHAT --> RETRIEVER
    VISION --> OPENAI
    VISION --> FOOD

    EMBEDDING --> OPENAI
    RETRIEVER --> PG
    PG --> RETRIEVER
    VALIDATOR --> CHAT
```

### 데이터 저장 영역

#### MySQL

사용자의 서비스 데이터를 저장합니다.

- Member
- Weight
- Food
- Exercise
- Chat
- Gamification

#### PostgreSQL + pgvector

공개 건강 지식 검색에만 사용합니다.

- 건강 지침 원문 Metadata
- Section Chunk
- Embedding Vector
- Source Information

---

<a id="implementation"></a>

## 5. 핵심 구현 포인트

### 5.1 개인 데이터와 RAG 데이터 분리

개인 건강 기록과 공개 건강 지식을 서로 다른 DB와 흐름으로 처리했습니다.

```text
개인 기록
→ MySQL
→ Health Tool
→ AI Chat

공개 건강 지식
→ PostgreSQL + pgvector
→ Retriever
→ Grounding
→ AI Chat
```

사용자의 개인 기록을 Embedding Query에 포함하지 않도록 분리했습니다.

### 5.2 서버를 Source of Truth로 사용

Android 화면 상태만 수정하지 않고, 기록 저장 후 서버 데이터를 다시 조회해 실제 저장 상태를 기준으로 화면을 갱신합니다.

AI, Gamification, 건강 기록 역시 서버에서 계산·검증된 값을 기준으로 처리합니다.

### 5.3 비동기 응답과 중복 요청 처리

AI Chat에서 네트워크 재연결이나 중복 요청으로 같은 응답이 여러 번 저장되지 않도록 `clientRequestId`를 사용합니다.

서버에서는 요청 상태를 `PENDING / SUCCEEDED / FAILED`로 구분하고, SSE 연결이 종료되어도 AI 처리 결과를 저장할 수 있도록 구성했습니다.

### 5.4 AI 결과를 그대로 신뢰하지 않는 구조

Vision과 RAG 모두 AI 결과를 바로 서비스 데이터로 사용하지 않습니다.

- Vision → FoodMaster 후보 검증
- RAG → Evidence / Source / Section 검증
- 숫자 Claim → 검색 근거 확인
- 개인 기록 → 실제 MySQL Tool 결과 사용

AI는 판단과 대화를 돕지만, 실제 서비스 데이터와 공식 근거는 별도로 검증합니다.

---

<a id="verification"></a>

## 6. 검증 현황

4.8.1 기준으로 다음 회귀 및 실제 연동 검증을 수행했습니다.

### Backend

- Spring Test: **651**
- Failures: **0**
- Errors: **0**

### Android

- JVM Test: **229**
- Device Regression Test: **51**
- `assembleDebug` 성공

### 실제 Android E2E

실제 Android → Spring → MySQL / PostgreSQL → OpenAI → SSE → Android 흐름으로 다음 시나리오를 확인했습니다.

- 일반 성인 운동 공식 지침 검색
- 영양 지침 검색
- 개인 운동 기록 없음 처리
- 개인 운동 기록 + 공식 지침 비교
- 서비스 범위 밖 질문 차단
- Prompt Injection 차단
- 근거 없는 정확한 수치 요청 제한
- Knowledge DB 장애 시 Fail-Closed

RAG 검색 평가는 TUNING / HOLDOUT Dataset을 분리해 진행했습니다.

---

<a id="limitations"></a>

## 7. 현재 한계

### Chat Intent Routing

4.8.1에서 RAG와 Scope Guard를 추가한 이후 일부 자연스러운 기존 Chat 요청이 지나치게 제한적으로 처리되는 문제가 확인되었습니다.

예:

- 가벼운 메뉴 추천
- 자연스러운 건강 코칭
- 운동 기록 요청
- 앱 기능과 기록 행동이 함께 포함된 요청
- 개발 환경이 생활 배경으로 등장하는 건강 질문
- 일부 짧은 영어 후속 질문

현재는 **기존 AI Chat을 기본 흐름으로 유지하고, 공식 건강 근거가 필요한 경우에만 RAG를 사용하도록 Chat / Knowledge Intent Routing을 개선 중**입니다.

해당 기능은 아직 완료되지 않았기 때문에 이 README에서는 구현 완료 기능으로 포함하지 않았습니다.

### Knowledge 범위

현재 RAG는 제한된 공식 건강 문서를 대상으로 합니다.

새 문서나 Section은 검토 및 Grounding Candidate 갱신 없이 자동으로 답변 근거에 포함하지 않습니다.

### 의료 기능

본 프로젝트는 의료 진단, 처방 또는 응급 판단을 목적으로 하지 않습니다.

고위험 의료 요청은 일반 건강 코칭과 분리해 제한적으로 처리합니다.

---
