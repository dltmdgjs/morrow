# Morrow Google 로그인 설정

로그인과 가입 화면의 `Google로 계속하기` 버튼은 Android Credential Manager로 계정을 선택한 뒤 Spring 서버에 ID token을 보냅니다. 서버가 Google 서명과 일회성 nonce를 검증해야 기존 로그인 세션을 저장합니다. 신규 회원은 건강정보 설정으로, 설정을 마친 회원은 기존 기록 화면으로 이동합니다. 같은 이메일의 기존 회원은 비밀번호 확인과 명시적 동의 후에만 연결합니다.

## Google Cloud 등록 확인

Google Cloud에서 Web OAuth 클라이언트와 Android OAuth 클라이언트를 같은 프로젝트에 등록합니다. Maps API 키는 로그인 설정을 대신하지 않습니다. Web Client ID는 공개 식별자이며 Client Secret, 서비스 계정 키 또는 Firebase 설정 파일은 이 로그인 구현에 넣지 않습니다. [Android 공식 설정 안내](https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation)를 참고하세요.

이번에 연결한 Web Client ID는 다음과 같습니다. Google Auth Platform의 Clients에서 해당 항목의 유형이 **웹 애플리케이션**인지 확인합니다.

```text
56745197662-n0d4kmiqiv1hr6me923cfe6o12oko8v2.apps.googleusercontent.com
```

Android 유형 클라이언트에는 현재 debug 앱의 아래 값을 등록합니다. 2026년 10월 8일 서명 보고서에서 확인한 값이며 개발 컴퓨터의 debug 서명 키가 바뀌면 다시 확인해야 합니다.

| 항목 | 값 |
| --- | --- |
| 패키지 이름 | `com.daniel.health.morrow` |
| SHA-1 | `40:04:B3:FD:E8:FA:6F:99:EB:D3:B2:F6:34:60:3D:7A:19:3F:96:A1` |

배포 APK와 Google Play 앱에는 실제 배포 서명 또는 Play App Signing 인증서에 맞는 Android 클라이언트도 등록합니다. 현재 release 서명은 구성되어 있지 않습니다. 별도 `.e2e` 패키지는 실제 Google 인증을 의도적으로 비활성화하므로 Google Cloud에 테스트용 앱으로 등록할 필요가 없습니다.

Google Auth Platform의 앱 이름과 연락처, 대상 사용자 설정도 확인합니다. 일반 사용자용 앱이라면 해당 프로젝트의 외부 사용자 설정을 사용하고, 테스트 사용자 제한이 적용되는 경우 로그인할 Google 계정을 테스트 사용자로 등록합니다. 이 구현은 기본 로그인 정보만 사용하며 Drive, Calendar 또는 건강 데이터 접근 권한을 요청하지 않습니다.

## 앱과 서버 설정

현재 앱과 서버에는 위 공개 Web Client ID가 기본값으로 연결되어 있습니다. 설정을 재정의할 때만 다음 항목을 사용합니다. 서로 다른 Web Client ID를 설정하면 서버가 Google token을 거부합니다.

| 대상 | 설정 | 적용 시점 |
| --- | --- | --- |
| Android | 환경변수 `MORROW_GOOGLE_WEB_CLIENT_ID` 또는 무시되는 `secrets.properties`의 `GOOGLE_WEB_CLIENT_ID` | 앱 다시 빌드 |
| Spring | 환경변수 `GOOGLE_AUTH_CLIENT_ID` | 서버 다시 시작 또는 새 버전 배포 |
| Spring | `GOOGLE_AUTH_ENABLED=false` | Google 로그인만 비활성화 |

로컬 debug 앱은 기존 `http://10.0.2.2:8080/` 주소를 사용합니다. 배포 앱에는 기존 `morrowProductionUrl` 설정으로 실제 HTTPS 서버 주소가 필요합니다. Google ID token, 앱 access/refresh token 또는 비밀번호를 로그나 채팅에 붙이지 않습니다. 서버에는 Google 공개 인증서 주소로 나가는 HTTPS 연결이 필요합니다.

## 새 테이블 반영

서버에는 회원과 Google 계정을 연결하는 `member_social_identities` 테이블이 추가됩니다. 기존 `members` 테이블과 비밀번호·건강 기록은 유지합니다. 기존 이메일 계정의 연결이나 신규 Google 가입은 실제 로그인 성공 시에만 저장됩니다.

현재 개발 설정의 `spring.jpa.hibernate.ddl-auto=update`는 새 서버 코드로 시작할 때 테이블을 추가할 수 있습니다. 반영 전에 접속 DB와 현재 테이블 상태를 확인합니다. 직접 스키마를 관리하는 환경에서는 [MySQL 생성 SQL](../myserver/sql/google_auth_social_identities.mysql.sql)을 검토해 적용합니다. 사용하는 DB에 맞는 방식 하나만 선택하고, 기존 테이블을 삭제하거나 앱 데이터를 초기화하지 않습니다. [백엔드 계약과 배포 주의사항](../myserver/GOOGLE_AUTH.md)에 상세 조건이 있습니다.

이번 구현·자동 검증에서 실행 중인 서버를 재시작하거나 사용자 MySQL에 SQL을 적용하지 않았으며, 실제 debug 앱도 설치하지 않았습니다. 새 서버 코드 실행과 Android 업데이트 후 실제 계정으로 확인합니다.

## 실제 계정 확인 순서

1. 서버에 새 코드를 반영하고 Android 앱을 다시 실행합니다. 기존에 로그인한 상태라면 앱의 로그아웃 기능으로 로그인 화면에 들어갑니다.
2. `Google로 계속하기`를 눌러 테스트용 Google 계정을 선택합니다. 계정 선택을 취소해도 로그인 화면이 유지되어야 합니다.
3. 신규 계정은 건강정보 설정을 완료한 뒤 기록 화면에 들어갑니다. 기존 Google 회원은 같은 회원 ID와 기록으로 돌아와야 합니다.
4. 기존 이메일 가입 회원과 이메일이 같다면 기존 비밀번호를 확인하는 화면이 표시되어야 합니다. 잘못된 비밀번호로는 연결되지 않고 올바른 비밀번호 확인 후에도 원래 기록이 유지되어야 합니다.
5. 앱을 다시 열어 세션 복구를 확인하고, 로그아웃 뒤에는 계정을 다시 선택할 수 있는지 확인합니다.

`Google 로그인을 사용할 수 없어요`가 나타나면 Web ID의 유형·동일 프로젝트, Android 패키지·SHA-1, 기기의 Google Play 서비스와 계정을 먼저 확인합니다. 서버의 `GOOGLE_LOGIN_UNAVAILABLE`은 기능 비활성화 또는 공개 인증서 연결 실패도 포함합니다. `GOOGLE_ACCOUNT_CONFLICT`은 다른 Google 계정에 이미 연결되어 있거나 기존 이메일 계정을 하나로 특정할 수 없는 경우이며 자동 병합하지 않습니다.

## 자동 검사 결과

2026년 10월 8일 최종 검사에서 Android 단위 436개, 격리 에뮬레이터 15개, 서버 관련 110개가 통과했습니다. 서버 110개는 Google 관련 65개와 기존 회원·비밀번호·JWT·접근 권한·운동 API 회귀 45개입니다. 실패·오류·건너뜀은 0개입니다. debug/e2e/검사 APK 빌드 성공, lint 오류 0개·경고 13개입니다. 경고는 기존 항목과 Gradle 최신 버전 안내이며 새 Google 버튼 관련 경고는 없습니다.

서버 검사는 임시 H2 메모리 DB, 실제 RSA 서명의 합성 token, 메모리 공개키와 모의 Google 검증기를 사용합니다. nonce·서명·issuer·audience·만료·재사용·계정 연결·트랜잭션 롤백·인증된 기록 조회·refresh 회전·logout을 검사했습니다. Android 검사는 IPv4 loopback 응답과 메모리 세션, 가짜 계정 제공자를 사용해 신규/기존 회원 이동, 연결 비밀번호 재시도, 취소·만료·화면 회전·늦은 응답·민감정보 해제를 확인했습니다. 실제 앱과 분리된 `.e2e` 앱만 데이터를 보존하는 방식으로 덮어 설치했습니다.

이 결과는 실제 Google 계정 선택과 등록된 OAuth 클라이언트, 운영 MySQL의 종단 간 검증 결과가 아닙니다. 위 실제 계정 확인 순서는 별도로 수행해야 합니다.

Android 검사를 재현하려면 debug 단위 검사와 e2e 빌드를 분리합니다.

```sh
./gradlew --offline --max-workers=1 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew --offline --max-workers=1 :app:assembleE2e :app:assembleE2eAndroidTest -PmorrowTestBuildType=e2e
```

격리 APK 두 개만 데이터 보존 설치한 뒤 다음 선택 검사를 실행합니다. 실제 앱 패키지에 이 검사를 실행하지 않습니다.

```sh
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.GoogleLoginStateTest,com.daniel.health.morrow.GoogleLoginUiTest,com.daniel.health.morrow.LiveStateGuardTest \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

인증 검증 기준은 [Google ID token 서버 검증 안내](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token)를 따릅니다. Google 계정 식별에는 변경 가능한 이메일 대신 검증된 `sub`를 사용합니다.
