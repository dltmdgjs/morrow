# 개발 및 검증 안내

[서비스 소개로 돌아가기](../README.md) · [Android 빌드·테스트](../MorrowAndroid/README.md)

서버 실행 설정, 구현 시의 판단, 검증 조건과 알려진 한계를 정리한 개발 문서입니다. 서비스 기능과 시연 화면은 루트 README에서 확인할 수 있습니다.

## 주요 설계 판단

### 1. 문서 검색보다 사용자 기록을 우선하는 코칭

최종 코칭 경로는 RAG를 사용하지 않습니다. 문서의 일부가 질문의 단어와 일치하더라도 사용자의 상황에 맞는 조언은 아닐 수 있었기 때문입니다.

서버가 조회한 목표·식사·운동·체중 기록을 AI에 제공하고, 답변에는 관찰한 사실과 실행할 행동을 연결합니다. 기간을 지정하지 않은 개인 코칭은 최근 7일을 참고하고, 기록 분석은 오늘·이번 주·이번 달 등 선택한 기간을 최대 31일 범위에서 다룹니다. 단순 기록 조회의 날짜 범위와는 별도로 처리하며, 미기록일은 섭취량 0으로 간주하지 않습니다.

- [기록 우선 코칭 생성기](../myserver/src/main/java/com/example/myserver/service/chatguard/RecordFirstCoachGenerator.java)
- [코칭용 기록 구성](../myserver/src/main/java/com/example/myserver/service/chatguard/RecordCoachingContextService.java)

### 2. 음식 인식과 영양 계산의 역할 분리

음식 사진은 **음식명 인식 → DB 후보 검색 → 첫 후보 기본 선택 → 섭취량 조정 → 최종 저장** 순서로 처리합니다. 사용자는 다른 후보로 변경하거나 제외할 수 있고, DB에서 유효한 후보를 찾지 못한 음식은 계산 대상에서 제외합니다.

사진에서 추정한 영양값을 확정 기록으로 저장하지 않습니다. 선택된 DB 음식과 입력량으로 계산하며, 후보 자동 선택은 사용자 조작을 줄이기 위한 기본값이지 인식의 정확성을 보장하는 장치는 아닙니다.

저장된 식사에는 당시 영양정보를 보관합니다. 이후 음식 마스터가 바뀌더라도 과거 기록의 수치가 조용히 달라지지 않도록 합니다.

- [식사 기록 모델](../myserver/src/main/java/com/example/myserver/domain/food/FoodRecord.java)
- [음식 식별·동명 후보 정책](../myserver/food-data/IDENTITIES.md)

### 3. 운동 계획 완료와 기록 저장을 하나의 작업으로 처리

운동 추천은 이름만 비슷한 선택지를 채우기보다 유산소·근력·스트레칭처럼 보완되는 구성을 지향합니다. 확인된 추천에서 계획을 만들고, 완료 확인 시 계획 상태와 운동 기록을 같은 트랜잭션에서 저장합니다.

중복 완료 요청으로 기록이 다시 생기지 않도록 서버에서 소유권·완료 상태를 검사합니다. 저장에 실패하면 완료 상태만 남지 않도록 함께 되돌립니다.

- [운동 계획 서비스](../myserver/src/main/java/com/example/myserver/service/WorkoutPlanService.java)
- [운동 계획 HTTP 통합 테스트](../myserver/src/test/java/com/example/myserver/WorkoutPlanHttpIntegrationTest.java)

### 4. 메뉴가 없는 식당에서도 탐색은 유지

Google에는 위치·반경을 보내 주변 식당을 찾고, AI에는 목표·기록과 확인된 공식 메뉴 후보를 제공합니다. GPS·Google 식당명·사진·리뷰는 이 개인화 AI 입력에 포함하지 않습니다.

확인된 메뉴가 있으면 영양정보의 공개 범위까지 활용합니다. 없으면 식당 유형과 조건부 주문 팁을 제공하되, 실제 판매 메뉴나 영양 수치를 만들어내지 않습니다. 브랜드 공통 메뉴에는 지점별 차이 안내를 표시하고, 미공개 영양값은 `null`로 유지합니다.

관련 후보가 부족한 경우에만 같은 반경에서 추가 검색을 한 번 수행합니다. AI 실패 시에도 일반 탐색을 제공하며, 개인화 결과는 기록·목표 스냅샷 기준으로 짧게 재사용하고 Google 검색 결과는 저장하지 않습니다.

- [식사 선택 안내 정책](../myserver/dining/MEAL_GUIDANCE.md)
- [기록·공식 메뉴 개인화](../myserver/dining/RECORD_MENU_PERSONALIZATION.md)
- [공식 메뉴 자료 구조](../myserver/dining/README.md)

### 5. 공개 정보·건강 기록·동의를 구분

커뮤니티에는 사용자가 공유하기로 선택한 기록만 스냅샷으로 게시합니다. 새 글·댓글은 사용자명 또는 익명을 선택할 수 있으며, 익명 댓글 번호는 게시글별 첫 작성 순서로 부여하고 같은 작성자는 같은 번호를 유지합니다.

Android 세션은 Keystore 기반 암호화 저장소로 보호하고 API 주소가 바뀌면 기존 인증 정보를 재사용하지 않습니다. 사진 분석·맞춤 식당 추천 동의는 목적·계정·API·버전을 구분해 저장하며, 같은 기기에서 로그아웃 후 같은 계정으로 로그인해도 유효한 선택을 유지합니다. 수동 메뉴 비교 동의를 자동 추천 동의로 승계하지 않습니다.

동의 철회·계정 전환 뒤 도착한 오래된 응답을 반영하지 않으며, 결과가 불확실한 저장 요청을 자동으로 반복해 중복 기록을 만들지 않습니다.

## 실행 방법

### 준비 사항

- 서버: JDK 17, MySQL, 서버용 Gradle Wrapper
- Android: Android Studio, SDK 37, 앱용 Gradle Wrapper
- Android Gradle 데몬은 저장소의 JVM 기준에 따라 **JDK 25**를 사용합니다. 앱의 Java 소스 호환 수준은 11입니다.
- 실제 음식·운동 CSV 및 운영 메뉴 카탈로그는 별도로 준비해야 합니다. 저장소의 예제 JSON은 실제 추천용 데이터가 아닙니다.

```bash
git clone https://github.com/dltmdgjs/morrow.git
cd morrow/myserver
```

### 서버 설정

다음 값을 실행 환경 또는 IDE 실행 설정에 지정합니다. Spring Boot가 임의의 `.env` 파일을 자동으로 읽는다고 가정하지 않습니다.

| 변수 | 용도 |
| --- | --- |
| `DB_URL` | MySQL JDBC 주소 |
| `DB_USERNAME` | DB 계정 |
| `DB_PASSWORD` | DB 비밀번호 |
| `JWT_SECRET` | Base64로 인코딩한 JWT 서명 비밀값, 디코딩 기준 32바이트 이상 |

기존 DB에 연결할 때는 스키마와 자료를 자동 변경하지 않도록 다음 옵션을 명시합니다.

```bash
./gradlew bootRun --args='--spring.jpa.hibernate.ddl-auto=validate --food-master.import.enabled=false --exercise-master.import.enabled=false --spring.jpa.show-sql=false'
```

현재 스키마와 맞지 않으면 `validate`는 시작을 중단합니다. 이를 피하려고 기존 DB에 무조건 `update`를 적용하지 말고, 필요한 스키마 변경을 검토·백업한 뒤 적용해야 합니다. 기본 설정에는 `ddl-auto=update`와 시작 시 자료 가져오기가 포함되어 있으므로 기존 DB에서는 위 옵션을 생략하지 않습니다.

새로 만든 **폐기 가능한 개발 DB**에서는 초기 스키마 생성에 한해 `update`를 사용할 수 있습니다. 커뮤니티 추가 스키마는 [커뮤니티 문서](../myserver/community/README.md)의 명시적 적용 절차를 확인합니다.

음식·운동 초기 가져오기는 아래 파일을 운영자가 준비한 경우에만 사용합니다. 실제 CSV는 Git에 포함되어 있지 않습니다.

```text
myserver/src/main/resources/data/food-master-v1.csv
myserver/src/main/resources/data/exercise-master-v1.csv
```

### 선택 기능 설정

| 기능 | 서버 설정 |
| --- | --- |
| AI 코치·사진 분석 | `SPRING_PROFILES_ACTIVE=ai`, `OPENAI_API_KEY`; 필요 시 `OPENAI_MODEL` |
| 주변 식당 검색 | `APP_PLACES_ENABLED=true`, `GOOGLE_PLACES_API_KEY` |
| 자동 식사 방향·메뉴 개인화 | `AI_DINING_GUIDANCE_ENABLED=true`, `AI_DINING_RECORD_MENU_ENABLED=true` |
| 별도 수동 메뉴 비교 | `AI_DINING_ENABLED=true` |
| 공식 메뉴 카탈로그 | `app.dining.official-menu-catalog.catalog-path`에 검수한 자료 파일 지정 |
| 운동 안내 | `EXERCISE_GUIDES_ENABLED=true`, `KSPO_API_KEY` |

AI 기능에는 키·프로필·기능 설정이 필요하며, 사진 분석·맞춤 식당 추천에는 해당 목적의 사용자 동의도 필요합니다. 카탈로그의 승인·출처·유효기간 검사를 우회하지 않습니다. 음식 사진·건강 기록·위치·API 키를 저장소에 올리지 않습니다.

Google 로그인과 Android 지도 키는 각각 [로그인 설정](../MorrowAndroid/GOOGLE_AUTH_SETUP.md), [지도 설정](../MorrowAndroid/GOOGLE_MAPS_SETUP.md)을 따릅니다. 서버용 Places 키와 Android Maps 키는 역할과 제한 설정이 다릅니다.

### Android 빌드

저장소 루트에서 실행합니다.

```bash
cd MorrowAndroid
./gradlew :app:assembleDebug
```

debug 기본 API 주소는 `http://10.0.2.2:8080/`입니다. 실기기는 접근 가능한 개발 PC 주소로 `morrowApiBaseUrl`을 지정해야 합니다. 선택 기능의 클라이언트 설정과 E2E 실행 방법은 [Android README](../MorrowAndroid/README.md)에 정리했습니다.

release는 실제 HTTPS API 주소와 서명이 필요합니다. 저장소의 기본 release 주소는 의도적으로 유효하지 않으며, 배포용 서명 설정은 포함하지 않습니다.

## 검증

아래는 **2026-11-13, 런타임 main `7024c71` 기준 검증 스냅샷**입니다. 문서 수정 때마다 다시 실행되는 CI 상태를 의미하지 않습니다.

| 구분 | 결과 |
| --- | --- |
| 서버 자동 테스트 | 2,255개 중 2,244 통과, 조건부 11개 제외, 실패·오류 0 |
| 서버 패키징 | `bootJar` 성공 |
| Android 단위 테스트 | 960개 통과, 실패·오류 0 |
| Android 정적 검사·빌드 | lint 오류 0·경고 25, debug·E2E·계측 APK 빌드 성공 |
| 격리 Android UI | 사진 확인·동의·피드·기록 팝업·도구 모음 69개 통과 |
| 실제 개발 API | 별도 가상 계정으로 76개 검증 항목 확인 |
| 기존 계정 보존 | 본 앱 읽기 전용 검사 1개 통과, 식사·운동·체중 기록 전후 동일 |
| 운동 영상 | 공개 영상 재생 1개, 오프라인 전체화면 11개 통과 |

서버의 제외 항목은 PostgreSQL 조건부 테스트 6개와 운영 CSV 조건부 테스트 5개입니다. 전체 테스트 실행에는 테스트 JVM 1GiB·Spring 컨텍스트 캐시 4개 제한을 사용했습니다.

실제 API 검증에는 날짜별 집계, 주간·월간 AI 분석, 운동 계획 완료의 중복 방지, 익명 댓글과 피드 동작, 공식 메뉴를 활용한 주변 추천이 포함됩니다. 가상 계정의 검증용 건강 기록과 게시물은 정리했으나, 삭제 API가 없는 테스트 계정·운동 계획 및 감사·진행 이력은 남아 있습니다.

공개 영상 검사는 첫 실행의 재생 대기 실패를 기록하고, 테스트의 화면 준비 조건을 보완한 뒤 재검증했습니다. 이를 앱 재생 코드의 수정이나 모든 네트워크 환경의 정상 동작으로 해석하지 않습니다.

검사별 조건·실패·재검증·보존 대조는 [고정 커밋의 상세 검증 보고서](https://github.com/dltmdgjs/morrow/blob/19b1e05ba67189ce59e8c688533e2dd9d2b4a9f9/MorrowAndroid/MAIN_DEPLOYMENT_VERIFICATION.md)에 구분했습니다.

### 로컬 자동 검사

```bash
# myserver 디렉터리에서
./gradlew test bootJar
```

```bash
# MorrowAndroid 디렉터리에서
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

연결된 실제 앱의 전체 계측 테스트를 무작정 실행하지 않습니다. UI 쓰기 검사는 별도 패키지·모의 서버를 사용하는 E2E 앱으로 분리하며, 실제 계정의 외부 AI 전송 검증에는 별도 동의가 필요합니다.

## 범위와 한계

- 사진 인식과 DB 기본 후보는 틀릴 수 있습니다. 사용자가 음식·섭취량을 수정할 수 있으며 사진만으로 정확한 영양정보를 보장하지 않습니다.
- 공식 메뉴는 전체 식당을 포괄하지 않습니다. 브랜드 공통 자료와 실제 지점 판매 구성은 다를 수 있고, 미공개 영양정보를 0으로 채우지 않습니다.
- 기록이 적으면 분석 근거도 제한됩니다. 앱의 목표·운동 소모량·AI 답변은 건강관리 참고용이며 진단·치료·알레르기 안전성을 보장하지 않습니다.
- 실제 Google OAuth, 개인 음식 사진의 AI 인식 정확도, 기기 GPS부터 지도 타일까지의 전체 동작과 모든 기종을 위 검증 결과로 보장하지 않습니다.
- 스토어 공개 배포에는 배포 서명·운영 인프라·공개 정책·계정 삭제 절차 등을 별도로 완성해야 합니다.

현재 커뮤니티는 피드만 제공합니다. 종료된 모임·챌린지 경로는 일반 사용 기능에서 제외했으며, 기존 자료를 자동 삭제하지 않습니다. 과거 설계·실험 문서는 이력 자료이며 현재 활성 기능의 목록이 아닙니다.

## README 시연 자료

루트 README의 영상·사진은 별도 `.e2e` 앱에서 실제 `LiveActivity`·`RecordActivity`를 사용해 촬영했습니다. 메모리 세션과 로컬 모의 응답으로 7일치 가상 기록을 표시했으며, 실제 계정·DB·Google·OpenAI에는 연결하지 않았습니다. 시연 중 기록 저장 요청도 보내지 않았습니다.

음식명·100g당 영양값은 제공된 음식 CSV의 현미밥, 달걀찜_새우젓, 시금치나물, 비빔밥, 배추김치, 샌드위치_닭가슴살을 사용했습니다. 운동명·MET는 제공된 운동 CSV의 빠른 걷기·스트레칭을 사용했습니다. 계정·목표·체중·날짜·섭취량·운동 시간과 게시글은 시연용입니다.

섭취량에 따른 영양값은 소수 둘째 자리, 저장 열량과 운동 소모량은 정수 반올림으로 계산했습니다. 화면의 오늘 섭취량 1,147kcal, 탄수화물 179.65g·단백질 45.84g·지방 27.01g, 운동 소모량 190kcal와 주간 섭취 11,544kcal·소모 843kcal를 대조했습니다. 원본 CSV는 변경하거나 저장소에 추가하지 않았습니다.

이 자료는 화면 사용 예시이며 실제 AI 답변 생성·외부 API·운영 계정의 연동 검증을 대신하지 않습니다.
