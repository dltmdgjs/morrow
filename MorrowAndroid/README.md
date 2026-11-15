# morrow Android

식사·운동·체중 기록, 통계, 커뮤니티와 AI 코치를 제공하는 Java 기반 Android 앱입니다. [서비스 소개](../README.md)와 [서버 실행 안내](../docs/DEVELOPMENT.md#실행-방법)를 참고합니다.

## 화면 구성

| 화면 | 역할 |
| --- | --- |
| 홈 | 날짜 선택·기록 표시, 섭취 게이지와 영양소 목표, 운동·체중 요약, 끼니별 식사 |
| 기록 팝업 | 홈에서 선택한 날짜의 식사·운동·체중 입력·수정 |
| 통계 | 최근 7일·30일 체중 곡선과 섭취·소모 열량 비교 |
| 코치 | 새 채팅·대화 목록, 기록 분석, 추천 식단·운동, 미션과 오늘의 운동 |
| 주변 식당 | 지도와 스와이프 카드, 반경 바, 메뉴별 좌우 카드·추천 이유·상세 게이지 |
| 커뮤니티 | 단일 피드, 게시글 상세 화면, 기록 공유·댓글·응원·저장·신고·차단 |

음식·운동 검색은 입력을 잠시 멈추면 결과를 갱신하고, 결과 카드 안에서 스크롤해 선택합니다. 섭취량·활동 시간·저장 영역은 대상을 선택한 뒤 표시합니다.

음식 사진은 AI가 찾은 한국어 음식명을 서버 DB 후보와 연결하고 첫 후보를 기본 선택합니다. 다른 후보 선택·제외와 섭취량 수정이 가능하며, DB 후보가 없는 음식은 계산에서 제외합니다. 영양값은 사진의 추정값이 아닌 선택한 DB 음식으로 계산하고, 최종 저장은 별도 동작입니다.

체중 입력은 드래그 체중계로 조정합니다. 운동 계획·미션 완료는 확인 팝업을 거치며, 운동 계획 완료는 서버에 운동 기록을 저장합니다.

식당 카드 안의 메뉴도 화살표나 좌우 스와이프로 한 장씩 확인합니다. 식당과 메뉴의 이동은 구분되며, 같은 검색 결과 안에서는 식당별로 보던 메뉴를 기억합니다. 다시 검색하면 첫 메뉴부터 표시합니다. 메뉴 출처는 식당 카드 하단에서 한 번만 제공합니다.

## 개발 환경

| 항목 | 설정 |
| --- | --- |
| UI | Java 기반 Android Views, 일부 XML 리소스 |
| Android | minSdk 26, compileSdk·targetSdk 37 |
| 빌드 | Gradle Wrapper 9.5.0, Android Gradle Plugin 9.3.1 |
| JVM | Gradle 데몬 JDK 25, Java 소스 호환 수준 11 |
| HTTP | Retrofit 2.11.0, OkHttp 4.12.0, Gson |
| 영상 | Media3 1.11.1 |
| 지도·로그인 | Google Maps SDK, Credential Manager |

Gradle 데몬 JVM 기준은 [gradle-daemon-jvm.properties](gradle/gradle-daemon-jvm.properties)에 있습니다. 서버의 JDK 17과 앱 빌드 JVM을 혼동하지 않도록 합니다.

## 빌드·실행

이 문서의 명령은 `MorrowAndroid` 디렉터리에서 실행합니다.

```bash
./gradlew :app:assembleDebug
```

일반 실행 진입점은 `WelcomeActivity`이며 로그인 상태에 따라 `LiveActivity`로 이동합니다. `MainActivity`는 독립 디자인 미리보기 화면으로 실제 서비스 진입점이 아닙니다.

### 빌드 변형

| 변형 | 용도·API 주소 |
| --- | --- |
| `debug` | 개발용 본 앱, 기본 `http://10.0.2.2:8080/` |
| `cloud` | AWS 실기기 테스트용 별도 패키지 `.cloud`, 명시한 HTTPS 주소만 사용 |
| `e2e` | 별도 앱 패키지, 고정 `http://10.0.2.2:18090/`, 지도·Google 로그인 비활성 |
| `release` | 실제 HTTPS API 주소·배포 서명 필요 |

실기기는 에뮬레이터의 호스트 주소 `10.0.2.2`를 사용할 수 없습니다. 접근 가능한 개발 PC의 사설 IP를 지정합니다. 아래 IP는 예시입니다.

```bash
./gradlew :app:assembleDebug -PmorrowApiBaseUrl=http://192.168.0.10:8080/
```

HTTP 허용은 개발 변형의 설정 범위에 한정합니다. 인증서 검증을 끄는 우회 구현은 사용하지 않습니다. release 기본 주소는 유효하지 않은 안전한 기본값이며, 저장소에는 배포용 서명 설정이 없습니다.

### AWS 실기기 테스트 APK

기존 본 앱을 덮어쓰지 않는 `morrow · AWS 테스트` 앱을 만듭니다. API 주소는 빌드할 때 명시하며, HTTPS·443 포트·서버 루트 주소만 허용합니다. 아래 주소는 문서용 예시이므로 실제 서버 주소로 바꿉니다.

```bash
./gradlew :app:verifyCloudBuildConfiguration
./gradlew :app:assembleCloud -PmorrowCloudApiBaseUrl=https://your-server.example/
```

결과는 `app/build/outputs/apk/cloud/app-cloud.apk`입니다. 개발용 서명으로 서명하며 Play 배포용 릴리스가 아닙니다. Android 8.0(API 26) 이상 기기에 설치할 수 있습니다.

```bash
adb install -r app/build/outputs/apk/cloud/app-cloud.apk
```

`.cloud`는 기존 앱과 패키지·로컬 저장소가 달라 기존 로그인·동의·사진·기록을 읽거나 지우지 않습니다. AWS에는 별도의 테스트 계정으로 로그인하며, 로컬 계정이 자동으로 복사되지는 않습니다. 같은 AWS 테스트 APK를 업데이트할 때는 같은 개발 서명을 유지하고 `-r`로 덮어 설치합니다. 기존 앱이나 AWS 테스트 앱을 제거하거나 데이터를 초기화할 필요가 없습니다.

맞춤 식당 추천 화면은 cloud 변형에서 활성화되지만, 실제 결과에는 서버의 외부 API 설정과 사용자 동의가 필요합니다. 지도 키에는 **`com.daniel.health.morrow.cloud`와 이 APK 서명의 SHA-1**을 추가하고, Google 로그인에도 해당 패키지·서명에 맞는 Android OAuth 클라이언트를 등록해야 합니다. 기존 앱의 허용 항목은 제거하지 않습니다. OpenAI·Places·운동 영상 API 키를 APK에 넣지 않습니다.

서버를 중지했다가 시작해 공인 IP가 바뀌면 유효한 새 HTTPS 주소로 APK를 다시 빌드합니다. 인증서 경고를 무시하거나 HTTP로 바꾸는 방식으로 우회하지 않습니다.

### 선택 기능과 키

| 항목 | 입력 방법 |
| --- | --- |
| Android 지도 키 | 환경 변수 `MORROW_MAPS_ANDROID_API_KEY` 또는 로컬 `secrets.properties`의 `MAPS_API_KEY` |
| Google 웹 클라이언트 ID | 환경 변수 `MORROW_GOOGLE_WEB_CLIENT_ID` 또는 로컬 `secrets.properties`의 `GOOGLE_WEB_CLIENT_ID` |
| 맞춤 식당 추천 | debug·E2E 빌드 속성 `morrowMealGuidanceEnabled=true` |

웹 클라이언트 ID는 로그인 토큰의 수신 대상을 지정하는 값입니다. 클라이언트 비밀값을 APK에 넣지 않습니다. OpenAI·Places·운동 안내 API 키는 서버에만 둡니다. 지도 키는 Android 패키지·인증서와 사용 API를 제한합니다.

- [Google 지도 설정](GOOGLE_MAPS_SETUP.md)
- [Google 로그인 설정](GOOGLE_AUTH_SETUP.md)

```bash
./gradlew :app:assembleDebug -PmorrowMealGuidanceEnabled=true
```

클라이언트 플래그만 켜도 추천이 활성화되는 것은 아닙니다. 서버의 AI 프로필·식당 개인화 설정·검수한 메뉴 자료와 사용자 동의가 함께 필요합니다. 위 속성은 release의 추천 플래그를 자동으로 켜지 않습니다.

## 코드 책임

| 위치 | 역할 |
| --- | --- |
| `LiveActivity` | 홈·통계·피드·코치와 채팅·추천 화면 연결 |
| `RecordActivity` | 날짜를 전달받은 기록 팝업과 검색·사진·직접 입력 |
| `remote/` | API 모델·저장소, 요청 취소, 세션·계정별 동의 저장, 외부 연동 |
| `data/` | 기록·차트·채팅 등 표시용 상태와 계산 모델 |
| `ui/` | 게이지·차트·아이콘·선택기·영상 등 화면 요소 |

서버는 영양·소모량 계산, 기록 집계, 권한과 완료 상태 검증을 담당합니다. 앱은 입력값과 서버 응답을 표시하고 세션·화면 생명주기에 맞춰 요청을 관리합니다.

현재 채팅은 REST 응답을 받아 표시하며 처리 중 상태를 제공합니다. 서버에 스트림 API가 남아 있더라도 앱이 토큰 단위로 답변을 그린다는 의미는 아닙니다.

## 데이터와 동의

- 세션은 Keystore 기반 AES-GCM 저장소를 사용합니다. 다른 API 주소로 전환할 때 기존 인증 정보를 재사용하지 않습니다.
- 사진 분석·맞춤 식당 추천 동의는 목적·계정·API·버전에 맞춰 저장합니다. 같은 기기에서 같은 계정으로 재로그인하면 유효한 선택을 유지합니다. 앱 삭제·재설치나 다른 기기까지 동기화된다는 의미는 아닙니다.
- 위치 사용 안내와 Android 위치 권한은 AI 전송 동의와 구분합니다. 맞춤 식당·메뉴 추천을 거절해도 일반 주변 검색은 제공합니다.
- 사진 선택·촬영과 외부 AI 분석 동작을 구분합니다. 전송 동의 전에 사진을 분석 API로 보내지 않습니다.
- 계정 변경·동의 철회 뒤 늦게 도착한 응답은 반영하지 않습니다. 저장 결과가 불확실한 요청을 자동 재시도하지 않습니다.

기존 설치를 업데이트할 때는 같은 패키지·서명으로 덮어 설치합니다. 보존 검증 과정에서 앱 데이터 초기화, 제거 후 재설치, 에뮬레이터 데이터 삭제를 사용하지 않습니다.

## 테스트

### 단위 테스트·정적 검사·빌드

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

### 격리 UI 검사

UI 쓰기 검사는 실제 로그인 앱이 아닌 별도 `e2e` 패키지와 모의 서버를 사용합니다.

```bash
./gradlew :app:assembleE2e :app:assembleE2eAndroidTest -PmorrowTestBuildType=e2e
```

기록 팝업과 커뮤니티 검사만 선택하는 예시입니다.

```bash
./gradlew :app:connectedE2eAndroidTest \
  -PmorrowTestBuildType=e2e \
  -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.RecordPopupJourneyTest,com.daniel.health.morrow.remote.CommunityExperienceJourneyTest
```

사진 관련 검사는 `PhotoMealReviewJourneyTest`, `PhotoMealConsentFlowTest`, `AndroidFoodPhotoConsentStoreTest` 등으로 분리되어 있습니다. 실제 서버·계정·외부 AI를 사용하는 검사는 조건과 동의 범위를 확인한 뒤 별도로 실행해야 합니다. 본 앱에 전체 `connectedDebugAndroidTest`를 무작정 실행하지 않습니다.

홈의 기존 게이지·글자 크기와 카드 순서, 연속 기록 배지의 터치 영역, 기록 버튼의 눌림 피드백·접근성, 큰 글자에서의 카드 정렬은 `HomeSummaryLayoutTest`로 검사합니다. 날짜 선택과 영양소·잔여 열량은 `HomeRecordDateStateTest`, `HomeMacroIntakeLayoutTest`, `HomeCalorieBalanceLayoutTest`로 따로 검증합니다.

### 최종 개발 환경 검증 스냅샷

2026-11-13의 런타임 main `7024c71` 기준으로 단위 테스트 960개, 격리 UI 검사 69개, 본 앱 읽기 전용 검사 1개가 통과했습니다. lint는 오류 0·경고 25였고 debug·E2E·계측 APK를 빌드했습니다. 운동 영상은 공개 영상 재생 1개와 오프라인 전체화면 11개를 별도로 확인했습니다.

검증 조건, 공개 영상의 첫 실패와 테스트 준비 조건 보완, 기존 기록 보존 대조는 [고정 커밋의 상세 보고서](https://github.com/dltmdgjs/morrow/blob/19b1e05ba67189ce59e8c688533e2dd9d2b4a9f9/MorrowAndroid/MAIN_DEPLOYMENT_VERIFICATION.md)에 있습니다. 이 수치는 모든 기기·네트워크나 사진 인식 정확도를 보장하는 지표가 아닙니다.

서비스 범위와 공개 배포 전 별도 작업은 [개발 문서](../docs/DEVELOPMENT.md#범위와-한계)에 정리했습니다. 과거 화면 구성·실험 결과는 Git 이력과 개별 검증 문서에서 확인할 수 있으며, 현재 앱은 홈·통계·커뮤니티·코치의 네 탭을 사용합니다.
