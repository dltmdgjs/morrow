# Morrow Google 로그인 백엔드 계약

Android에서 받은 Google ID token을 서버에서 검증한 뒤 Morrow의 기존 access token과 refresh token을 발급한다. Google 이메일은 연락처 정보로만 사용하고, 계정의 영구 식별자는 Google의 검증된 `sub`이다. 기존 회원의 건강 기록과 `profileCompleted` 상태를 유지하며 이메일 일치만으로 계정을 연결하지 않는다.

## Google 설정

`GOOGLE_AUTH_ENABLED`는 기본 `true`이며 `false`이면 두 Google 인증 API가 `503 GOOGLE_LOGIN_UNAVAILABLE`을 반환한다. `GOOGLE_AUTH_CLIENT_ID`로 Web 유형 OAuth Client ID를 재정의할 수 있다. 설정을 생략하면 아래 공개 식별자를 사용한다.

```text
56745197662-n0d4kmiqiv1hr6me923cfe6o12oko8v2.apps.googleusercontent.com
```

Android의 서버 대상 Client ID와 백엔드 검증 audience는 반드시 같은 Web Client ID여야 한다. Android 유형 Client ID, Maps API key, Client Secret 및 서비스 계정 키는 이 값의 대체물이 아니다. 디버그 및 배포 앱의 패키지와 서명 인증서를 Google Cloud의 Android OAuth 클라이언트에 등록한다. Client Secret이나 서비스 계정 키를 앱 또는 서버에 추가하지 않는다.

## 로그인 요청

로그인 화면에서 `POST /api/auth/google/challenge`를 호출한다. 기존 Morrow 세션은 필요하지 않다. 두 Google POST는 기존 공개 로그인 API처럼 오래된 Morrow Bearer 헤더가 있어도 Google 검증으로 진행한다. 다른 HTTP 메서드나 회원 기록 API의 인증을 생략하지 않는다. 응답은 다음 세 필드만 포함한다.

```json
{"challengeId":"opaque-id","nonce":"opaque-nonce","expiresAt":"2026-10-08T00:05:00Z"}
```

Android는 응답의 `nonce`를 Credential Manager Google 요청에 그대로 전달한다. Google ID token을 얻으면 `POST /api/auth/google`에 전송한다.

```json
{"challengeId":"opaque-id","idToken":"google-id-token"}
```

서버는 Google API Client 2.9.1의 `GoogleIdTokenVerifier`로 RSA 서명, Google issuer, 설정한 단일 audience, 발급 시각과 만료를 검증한다. 추가로 요청 nonce, 비어 있지 않은 `sub`, Boolean `email_verified=true` 및 이메일을 확인한다. 공개 인증서를 캐시하며 Google ID token이나 비밀번호를 Google에 전송하지 않는다. 인증서 요청은 HTTPS의 고정된 Google 인증서 주소만 허용하고 연결 2초 및 요청 전체 5초 제한을 둔다.

성공 응답은 HTTP 200이며 기존 `AuthSessionResponse` 계약 그대로다.

```json
{"accessToken":"morrow-access-token","refreshToken":"morrow-refresh-token","accessTokenExpiresAt":"2026-10-08T00:30:00Z","refreshTokenExpiresAt":"2026-11-07T00:00:00Z","member":{"id":1,"profileCompleted":false}}
```

위 member는 필수 필드만 표시한 예시다. 실제 응답은 기존 `MemberResponse`의 이름, 이메일 및 프로필 필드를 포함한다. 새로운 Google 회원은 기존 3인자 회원 생성 흐름을 사용하므로 `profileCompleted=false`이며, 기존 초기 프로필 설정 화면으로 이동한다. 현재 체중 등 필수 프로필 정보를 저장한 후 완료 상태가 true가 된다.

## 기존 계정 연결

Google subject로 이미 연결된 회원이 있으면 같은 회원으로 로그인한다. 이후 Google 이메일이나 이름이 변경되어도 기존 회원 ID, 이름, 이메일 및 기록을 자동 변경하지 않는다.

연결된 subject가 없지만 같은 이메일의 기존 회원이 있으면 `409 GOOGLE_ACCOUNT_LINK_REQUIRED`을 반환한다. 사용자가 기존 계정 비밀번호를 명시적으로 입력한 경우에만 같은 challenge와 **완전히 동일한 ID token**으로 다시 요청한다.

```json
{"challengeId":"opaque-id","idToken":"same-google-id-token","existingPassword":"existing-account-password"}
```

비밀번호는 기존 비밀번호 검증과 일치해야 하며 입력 최대 길이는 100자다. 실패하면 `422 GOOGLE_LINK_PASSWORD_INVALID`을 반환하고 같은 challenge에 최대 5번의 실패만 허용한다. 다른 Google subject에 이미 연결된 회원 또는 서로 구분할 수 없는 대소문자 변형 이메일 회원은 `409 GOOGLE_ACCOUNT_CONFLICT`으로 종료한다. 비밀번호를 알아도 다른 Google 계정을 자동 재연결하지 않는다.

## 오류 응답

기존 `ErrorResponse`의 `status`, `message`, `errors`, `timestamp`를 유지하고 `code`를 추가한다. 오류에는 이메일, 토큰, 비밀번호 또는 provider subject를 넣지 않는다.

| 상태 | 코드 | Android 처리 |
| --- | --- | --- |
| 401 | `GOOGLE_CHALLENGE_INVALID` | 새 challenge부터 다시 시작 |
| 401 | `GOOGLE_TOKEN_INVALID` | Google 로그인부터 다시 시작 |
| 409 | `GOOGLE_ACCOUNT_LINK_REQUIRED` | 같은 token과 challenge로 기존 비밀번호 입력 |
| 409 | `GOOGLE_ACCOUNT_CONFLICT` | 기존 로그인 방법 안내 |
| 422 | `GOOGLE_LINK_PASSWORD_INVALID` | 5회 제한 안에서 비밀번호 재입력 |
| 503 | `GOOGLE_LOGIN_UNAVAILABLE` | 잠시 후 재시도 또는 기존 로그인 안내 |

동시 신규 가입의 DB 유일 제약 충돌은 부분 저장 없이 롤백하고 일반적인 `GOOGLE_ACCOUNT_LINK_REQUIRED`으로 응답한다. 동일한 검증 토큰을 재시도하면 이미 생성된 subject 연결을 찾을 수 있다. 원시 제약 이름이나 DB 오류 내용을 응답에 노출하지 않는다.

## Challenge와 트랜잭션

challenge ID와 nonce는 각각 SecureRandom으로 생성한 32바이트 값을 URL-safe Base64로 표현한다. 유효 기간은 5분이고 프로세스당 최대 4096개를 보관한다. 살아 있는 항목을 강제로 제거하지 않으며 가득 차면 새 challenge 요청에 503을 반환한다.

Google 검증 동안 DB 트랜잭션을 열지 않는다. 검증 후 별도 `REQUIRES_NEW` 트랜잭션에서 회원, social identity 및 refresh session을 함께 저장한다. 해당 트랜잭션이 커밋된 후에만 challenge를 소비한다. DB 작업이 실패하면 세 항목이 모두 롤백되고, 이미 검증된 정확히 같은 token으로만 재시도할 수 있다. 재시도 때도 Google token을 다시 검증해 만료 검사를 우회하지 않는다.

같은 challenge의 동시 요청에는 하나의 exclusive attempt만 허용한다. 성공, 잘못된 Google token, account conflict, 만료 및 비밀번호 실패 5회에 도달하면 challenge를 사용할 수 없다. 서버를 재시작하면 메모리 challenge가 사라지므로 새 Google 로그인을 시작해야 한다. 여러 서버 인스턴스에 배포하려면 로그인 요청을 동일 인스턴스로 보내는 방식 또는 만료와 일회성 처리가 가능한 공유 저장소가 필요하다.

## 회원 DB와 배포

기존 `members` 테이블, `password NOT NULL` 및 기존 비밀번호 데이터는 변경하지 않는다. 새 Google 전용 회원에는 회원마다 새로 생성한 256비트 무작위 비밀번호의 BCrypt 해시만 저장하며 원문은 저장하거나 반환하지 않는다. 공통 임시 비밀번호나 추측 가능한 값은 사용하지 않는다.

추가 테이블 `member_social_identities`에는 `(provider, provider_subject)` 및 `(member_id, provider)` 유일 제약을 둔다. `local_password_auth_disabled=true`인 Google 전용 회원의 이메일과 비밀번호 로그인을 차단한다. 기존 계정을 비밀번호로 연결한 경우에는 이 값이 false이므로 기존 로그인을 계속 사용할 수 있다. 이 플래그는 새 테이블에만 있어 기존 회원 테이블의 스키마 변경이 필요 없다.

수동 적용용 SQL은 `sql/google_auth_social_identities.mysql.sql` 및 `sql/google_auth_social_identities.postgresql.sql`이다. 사용하는 DB와 기존 `members.id` 타입을 확인한 운영자가 적합한 파일을 선택해 적용한다. 두 파일을 모두 실행하지 않는다. 테이블 삭제나 기존 데이터 변경은 포함하지 않는다. 현재 애플리케이션의 Hibernate `ddl-auto=update`는 다음 서버 시작 시 새 엔티티 테이블을 생성할 수 있으므로 배포 전에 적용 방식과 기존 테이블 상태를 확인한다.

## 격리 테스트

일반 테스트 설정은 Google 인증을 비활성화한다. Google HTTP 테스트만 기능을 켜며 검증기는 Mockito로 대체하고, 명시적인 임시 H2 메모리 DB를 사용한다. 암호 검증 fixture는 JCA로 만든 실제 RSA 서명과 메모리 공개키를 사용해 Google 서버 없이 변조, issuer, audience, 시간, nonce 및 검증 이메일 거부를 확인한다. Challenge 테스트는 가짜 시계로 만료와 동시성, 용량 및 재사용 제한을 확인한다.

관련 테스트 파일은 `GoogleAuthHttpIntegrationTest`, `GoogleAuthDisabledHttpIntegrationTest`, `GoogleIdTokenVerificationServiceTest`, `GoogleLoginChallengeStoreTest` 및 `GoogleAuthServiceTest`다. 운영 DB나 실제 Google 계정으로 자동 테스트하지 않는다. 출시 전에는 별도로 등록한 테스트 계정과 Android 서명 설정을 이용해 계정 선택, 사용자 취소, 기존 계정 연결, 신규 초기설정 및 세션 재접속을 확인한다.

2026년 10월 8일 최종 실행에서는 Google 관련 65개와 기존 회원·비밀번호·JWT·접근 권한·운동 API 회귀 45개, 총110개가 통과했다. 실패·오류·건너뜀은 0개다. 테스트 JVM에 H2 URL·드라이버·계정과 합성 JWT 키를 명시하고, 음식/운동 데이터 가져오기와 외부 AI를 껐다. Google HTTP 검증기는 모의 구현, 서명 검사는 실제 RSA 합성 키를 사용했다. 오래된 Bearer 헤더로 Google 재로그인이 가능한지, 다른 HTTP 메서드와 회원 기록은 계속 보호되는지도 검사했다. 실제 Google OAuth 클라이언트·Google 계정·운영 MySQL의 종단 간 검증을 뜻하지 않는다.

Google 서명 검증 참고: [GoogleIdTokenVerifier 공식 구현](https://github.com/googleapis/google-api-java-client/blob/main/google-api-client/src/main/java/com/google/api/client/googleapis/auth/oauth2/GoogleIdTokenVerifier.java), [Google 공개키 관리자 공식 구현](https://github.com/googleapis/google-api-java-client/blob/main/google-api-client/src/main/java/com/google/api/client/googleapis/auth/oauth2/GooglePublicKeysManager.java).
