# Google 지도·주변 식당 설정

Google Cloud 프로젝트·키·결제는 사용자가 관리하며, 아래는 앱과 서버에 연결하는 설정 안내입니다. 현재 개발 앱에는 지도 키가 설정되어 있습니다. 키가 없는 앱도 실행되며 주변 식당 화면에서 설정 안내를 표시합니다. 외부 Google Maps 검색도 사용할 수 있습니다.

## 1. 프로젝트 준비

1. [Google Cloud 콘솔](https://console.cloud.google.com/)에서 본인 프로젝트를 만듭니다.
2. Maps Platform 사용을 위한 결제를 설정합니다. **유료 사용량이 발생할 수 있습니다.** 예산 알림과 API 할당량을 먼저 설정하세요. 예산 알림 자체가 비용을 자동 차단하는 장치는 아닙니다.
3. API 라이브러리에서 **Maps SDK for Android**, **Places API (New)**를 활성화합니다.

근거: [Maps SDK 설정](https://developers.google.com/maps/documentation/android-sdk/start), [Nearby Search](https://developers.google.com/maps/documentation/places/web-service/nearby-search). 이번 작업은 Cloud 프로젝트 생성·키 발급·결제 등록·실제 Google 유료 조회를 수행하지 않았습니다.

## 2. 키는 두 개로 분리

| 키 | 사용 위치 | 제한 |
| --- | --- | --- |
| Android 지도 키 | morrow APK의 지도 표시 | Android 앱 제한: 패키지 + 서명 SHA-1. API 제한: Maps SDK for Android만 |
| 서버 장소 검색 키 | Spring 서버의 Places 조회 | 서버 공인 IP 제한. API 제한: Places API (New)만 |

서버 키를 Android 앱이나 채팅에 붙이지 마세요. Android 지도 키는 APK에서 추출될 수 있으므로 콘솔 제한이 필수입니다. 공개 저장소에 올리거나 로그·스크린샷으로 공유하지 않습니다.

현재 debug 앱 패키지:

`com.daniel.health.morrow`

이 컴퓨터의 debug 서명 SHA-1 (2026-09-28 확인, 공개 인증서 지문):

`40:04:B3:FD:E8:FA:6F:99:EB:D3:B2:F6:34:60:3D:7A:19:3F:96:A1`

배포 때는 이 debug 지문이 아니라 실제 release/Play App Signing 인증서 지문을 추가해야 합니다. 키스토어를 바꾸거나 다른 개발 PC에서 빌드하면 debug 지문도 달라질 수 있습니다.

## 3. Android 지도 키 설정

Android Studio에서 프로젝트 루트 `MorrowAndroid`에 **secrets.properties**를 본인이 만들고 다음 키를 설정합니다. 이 파일은 이미 Git 제외 대상입니다. 실제 키 파일은 이번 작업에서 만들지 않았습니다.

```properties
MAPS_API_KEY=여기에_Android_지도_키
```

또는 Android Studio/빌드 프로세스의 환경변수 `MORROW_MAPS_ANDROID_API_KEY`를 사용합니다. 환경변수가 파일보다 우선합니다. 키를 입력한 뒤 앱을 **다시 빌드·설치**해야 반영됩니다.

e2e 빌드는 키를 설정했더라도 지도 키와 지도 활성 플래그를 강제로 끕니다. 자동 테스트에서 외부 지도 호출을 막기 위한 조치입니다.

지도 키와 별도로 앱의 **Spring 서버 주소**도 맞아야 합니다. debug 기본 `http://10.0.2.2:8080/`은 에뮬레이터 전용입니다. 실기기는 같은 네트워크의 개발 PC 주소를 `-PmorrowApiBaseUrl=http://192.168.0.10:8080/`처럼 빌드할 때 지정하세요. 배포는 실제 HTTPS 서버 루트 주소를 `-PmorrowProductionUrl=https://your-api.example/`로 지정합니다. 주소에 `/api/`를 붙이지 않습니다. 위 주소는 예시이며 release 기본 `https://api.invalid/`는 사용할 수 없는 자리표시자입니다.

## 4. Spring 장소 검색 키 설정

Spring 실행 설정의 환경변수에 다음 두 항목을 추가합니다. 파일에 실제 키를 커밋하지 마세요.

```text
GOOGLE_PLACES_API_KEY=본인의_서버_장소_검색_키
APP_PLACES_ENABLED=true
```

설정 후 Spring을 재시작합니다. 서버는 기본적으로 비활성이며 키가 없거나 Google이 오류를 반환하면 가짜 목록 없이 사용 불가 상태를 반환합니다.

개발 PC가 유동 IP라면 서버 키의 IP 제한도 실제 외부 송신 IP와 일치해야 합니다. 문제 해결을 위해 제한을 모두 해제한 키를 공개 배포하지 마세요.

## 5. 채팅방 스키마와 서버 재시작

채팅방 구분에 `chat_conversations.room_title VARCHAR(80) NULL` 컬럼이 추가됐습니다. 기존 행은 null 그대로 둡니다.

현재 개발 서버 설정은 `spring.jpa.hibernate.ddl-auto=update`입니다. 새 코드로 재시작하면 추가 컬럼 반영을 시도합니다. **실제 MySQL에는 이번 작업에서 직접 적용하지 않았습니다.** 운영 환경은 백업과 정식 마이그레이션 절차를 따르세요. 테이블 삭제나 create/create-drop 전환은 필요하지 않습니다.

[서버 계약과 마이그레이션 설명](../myserver/verification/morrow-e2e/ROOMS_PLACES_CONTRACT.md)

## 6. 앱에서 확인

1. 새 morrow 앱에 로그인합니다.
2. 코치 → **주변 식당**을 선택합니다.
3. 첫 진입에서 설명을 확인하고 **동의하고 현재 위치 확인**을 누릅니다. 이 기기에 동의한 기록이 있으면 설명을 생략하고 검색합니다. 아래 **위치 사용 설정**에서 언제든 동의를 해제할 수 있습니다.
4. 위치 권한을 선택합니다. 백그라운드 위치 권한은 요청하지 않습니다.
5. 식당 목록과 지도 핀을 확인합니다. 기본1.5km, 선택한 반경 이내 최대20개이며 Google 인기 순서를 유지합니다. 별도 동의 후 직접 누르는 메뉴 비교는 연결된 공식 메뉴와 식사 기록을 참고하며 식당 순서를 바꾸지 않습니다. 승인된 메뉴명은 영양정보 없이도 비교할 수 있고 이 경우 ‘메뉴명 기준 참고’로 구분합니다.
6. 검색 반경 오른쪽 새로고침 아이콘으로 다시 찾습니다. 선택한 식당 카드가 보이면 사진이 자동 표시됩니다. 사진을 탭하면 개별 원본, 작은 제공자 이름을 탭하면 프로필을 열 수 있습니다. 식당의 **Google Maps에서 보기**로 상세 정보를 엽니다.

앱은 주변 식당 진입·반경 확정·새로고침 동작에서 전경 위치를 한 번 조회합니다. 동의 버전만 기기에 기억하며 OS 위치 권한은 별도로 확인합니다. 위치와 장소 응답은 앱/서버의 별도 DB·파일·대화 기록에 저장하지 않고, 위치는 검색을 위해 서버와 Google에 전달됩니다. 지도 SDK가 제공하는 출처 표시는 숨기지 않습니다.

공식 출처가 없는 메뉴·영양은 추정하지 않으며, 식당의 건강식 인증이나 질환·알레르기 안전성을 판정하지 않습니다. 실제 위치 대신 테스트 도시·장소를 쓰는 경우에도 사용자가 확인할 수 있는 테스트 환경에서만 설정하세요.

### 평점·사진 설정과 비용 (0.6.4 자동 표시)

별도 Google API나 키를 추가할 필요 없이 기존 **Places API (New)** 서버 키를 사용합니다. 새 Spring 코드로 재시작하면 평점·평가 수·사진 메타데이터를 검색 응답에 포함합니다. 기존 Maps SDK Android 키와 제한은 그대로 유지하세요.

Nearby Search의 `rating`·`userRatingCount`는 **Enterprise SKU** 필드입니다.0.6.4부터 선택된 식당 카드가 화면에 보이면 별도의 Place Photos 조회를 자동 수행하므로 사진 요청 비용이 발생할 수 있습니다. 주변 카드·스와이프 미리보기는 미리 요청하지 않으며 같은 표시 중 반복 레이아웃으로 중복 요청하지 않습니다. 실패 시 자동 반복하지 않고 직접 재시도를 제공합니다. 사진은 메모리 전용이고 일시 중지·화면 종료·카드 전환 때 정리하므로 복귀하면 다시 조회할 수 있습니다. 기존 서버의 사진 요청 제한은 유지합니다. Google Cloud의 SKU별 가격·할당량·예산 알림을 확인하세요. 예산 알림은 비용 차단이 아닙니다. [공식 검색 필드·과금 등급](https://developers.google.com/maps/documentation/places/web-service/nearby-search), [사진 API](https://developers.google.com/maps/documentation/places/web-service/place-photos)

사진은 인증된 Spring API를 거쳐 받아 키가 앱이나 사진 URL에 노출되지 않습니다. 큰 제공자·원본 버튼은 없으며 작은 제공자 이름·프로필 링크와 사진 탭으로 개별 원본 접근을 유지합니다. 사진 출처가 없거나 안전하지 않으면 사진을 표시하지 않습니다. 평점과 평가 수만 표시하고 리뷰 본문은 가져오지 않으므로 별도 리뷰 정책 버튼도 제거했습니다. 사진만 실패한 경우 해당 카드에서 다시 시도할 수 있고 식당 목록과 메뉴는 유지됩니다. 검색 결과·사진·사진 이름을 별도 파일/DB에 저장하지 않습니다. [Google 사진·출처 표시 정책](https://developers.google.com/maps/documentation/places/web-service/policies#photos_and_reviews)

## 문제 확인

### 위치 확인은 됐지만 식당 서비스가 사용 불가일 때

2026-10-03 실제 서버의 기능 활성화와 키 존재를 확인한 뒤, 같은 Java17로 Google Places에 진단 요청했다. Google은403 `PERMISSION_DENIED`, 원인 `API_KEY_IP_ADDRESS_BLOCKED`를 반환했다. 이는 앱의 위치·지도 문제가 아니라 서버용 키의 IP 허용 목록에 현재 서버의 공인 송신 IP가 없는 상태다.

Google Cloud → **API 및 서비스 → 사용자 인증 정보 → 서버용 Places 키**를 연다. **애플리케이션 제한사항 → IP 주소**에 Google 오류 응답에서 확인한 현재 공인 송신 IP를 추가하고 저장한다. **API 제한사항은 Places API (New)**로 유지한다. Android 지도 키의 패키지/SHA-1 제한은 변경하지 않는다. `localhost`, `127.0.0.1`, 에뮬레이터의 `10.0.2.2`, 내부 `192.168.x.x` 주소가 아니라 Google에 보이는 출구 주소가 필요하다.

같은 키의 허용 IP만 수정했다면 앱을 다시 빌드할 필요는 없다. 저장 후 앱에서 다시 시도한다. 키 자체를 새로 바꿨다면 서버 환경변수도 갱신한 뒤 Spring을 재시작한다. 학교·집·VPN 등 인터넷 연결이 바뀌면 공인 송신 IP도 달라질 수 있다. 제한을 없애는 대신 필요한 실제 서버 IP만 허용한다.

[Google 공식 서버 키 IP 제한 안내](https://developers.google.com/maps/api-security-best-practices)

### 식당 목록은 나오는데 지도만 비어 있을 때 (2026-09-29 확인)

식당 목록은 Mac의 Spring 서버가 Google에 요청하지만, 지도 타일은 Android가 Google에 직접 요청합니다. 따라서 서버 검색이 성공해도 에뮬레이터 DNS가 고장 나면 지도는 표시되지 않습니다.

이번 실행 환경에서는 지도 로그의 `Error requesting API token. StatusCode=UNAVAILABLE`와 함께 `UnknownHostException: www.google.com`이 확인됐습니다. 이는 그 자체로 키 제한 오류를 의미하지 않습니다. 에뮬레이터에서 Google 도메인 조회가 실패했고, 명시적 DNS로 같은 AVD를 다시 시작하자 도메인 조회가 복구됐습니다.

재발 시 실행 중인 해당 에뮬레이터를 먼저 종료한 뒤, 터미널에서 다음처럼 실행합니다. 앱 데이터는 유지하며 **Wipe Data는 사용하지 않습니다.** 다른 AVD 이름을 사용하는 경우 이름만 바꾸세요.

아래 `ANDROID_HOME`은 본인의 Android SDK 설치 위치로 설정되어 있어야 합니다.

```sh
"${ANDROID_HOME}/emulator/emulator" -avd Medium_Phone -dns-server 8.8.8.8,8.8.4.4 -no-snapshot-load
```

이 옵션은 해당 에뮬레이터 실행에만 적용하며 Mac 전체 DNS를 바꾸지 않습니다. 학교·회사 네트워크가 외부 DNS를 차단하면 네트워크 관리자가 허용하는 DNS 주소를 사용하세요. 키 제한을 풀어서 해결하지 마세요.

[Android 공식 에뮬레이터 DNS 안내](https://developer.android.com/studio/run/emulator-networking-dns)

### 현재 위치를 확인하지 못할 때 (0.5.1 보완)

이 화면은 지도 타일이나 Spring 오류와 다릅니다. 위치 권한·기기 위치 기능이 켜져 있어도 새로운 위치를 받지 못하면 식당 검색 요청 전 단계에서 멈춥니다. 2026-10-03에는 기기에 남은 위치가 약34분 전 값인 상태를 확인했습니다.

앱은 활성 `fused/network/GPS`를 같은25초 제한 안에서 확인합니다. 한 방식이 null·오래된 값·오류를 반환해도 나머지는 계속 확인하며, 첫 유효한 현재 위치 하나로만 검색합니다. 60초 초과·미래 시각·잘못된 좌표는 사용하지 않습니다. 화면 종료나 시간 초과 때 위치 요청을 취소하며, 대략적인 위치 권한도 유지합니다. 앱에 고정 도시 좌표를 넣은 것은 아닙니다.

에뮬레이터에서 원하는 테스트 지역을 설정하려면:

1. 에뮬레이터 옆 **⋮ (More)** → **Location** → **Single points**를 엽니다.
2. 원하는 지역을 검색하거나 지도에서 선택합니다.
3. **Set location**을 누릅니다. **Save point**만 누르면 현재 위치가 전달되지 않습니다.
4. 앱으로 돌아와 **검색 반경 오른쪽 새로고침 아이콘**을 누릅니다.

현재 실행 중인 에뮬레이터에는 검증용 서울 시청 위치를 전달했습니다. 사용자의 실제 위치를 의미하지 않습니다. 다른 지역의 식당을 확인하려면 위 방법으로 변경하세요. 실기기는 에뮬레이터 설정 대신 기기 위치 기능과 앱의 전경 위치 권한을 사용합니다.

근거: [Android 에뮬레이터 위치 설정](https://developer.android.com/studio/run/emulator-extended-controls#location), [LocationManager 현재 위치 요청](https://developer.android.com/reference/android/location/LocationManager).

### 기록 기반 추천과 실제 메뉴

- 앱은 새 `/api/members/{memberId}/nearby-restaurants/recommendations` API를 사용합니다. 이전 서버가 404를 반환하면 기존 목록을 한 번 요청하고 서버 업데이트 안내를 표시합니다.
- 목표·오늘 음식·운동·최근 7일 기록·최근 체중은 자체 서버 안에서만 조합합니다. Google Places 요청에 건강정보를 포함하지 않습니다.
- Google Places는 지도 앱의 메뉴 목록·영양정보를 공개 Place 필드로 제공하지 않습니다. 공식 출처, 정확한 식당 ID, 알려진 분량과 확인·만료일을 검수한 독립 메뉴 자료를 연결합니다. 현재 로컬 자료의 운영 승인 지점 연결은 0개입니다. 분량·영양이 미공개인 승인 메뉴는 메뉴명만으로 비교할 수 있지만, 이 변경이 검토 중인 자료를 승인하거나 Google 지도 메뉴를 자동 수집하는 것은 아닙니다. [비교 조건과 연결 안내](../myserver/dining/MENU_COMPARISON.md)
- 메뉴가 없으면 가까운 식당과 기록에 맞춘 선택 가이드를 표시합니다. 일반 음식 DB를 식당 메뉴로 간주하거나 메뉴·영양값을 추정하지 않습니다. 영양정보 미공개는 0이 아니라 미확인으로 표시합니다.
- 공식 영양값이 있는 메뉴는 저장된 목표와 기록 구성에 대한 **계획 참고 비교**입니다. 질환·알레르기에 맞는 안전한 메뉴라는 인증은 아닙니다.

| 증상 | 확인 |
| --- | --- |
| 앱 안 지도 설정 안내 | 키 설정 후 재빌드했는지, debug/e2e 중 어떤 앱인지 |
| 지도 빈 화면 / 지도 로딩 실패 | Maps SDK 활성화, 패키지·SHA-1 제한, 결제, 네트워크 |
| 장소 서비스 사용 불가 | 서버 환경변수 두 개, Places API 활성화, 서버 키의 API/IP 제한, 할당량 |
| 위치 확인 실패 | 기기 위치 기능, 권한, 실내 수신, 에뮬레이터의 위치 설정 |
| 새 채팅 404 | Spring 새 코드 재시작 여부 |

## 배포 전 남은 것

실제 키로 지도 타일·장소 검색·청구 한도 및 실기기 위치를 검증해야 합니다. 공개 **이용약관·개인정보처리방침**을 마련하고 위치의 처리·제3자 전달을 안내해야 합니다. 앱에 임의의 가짜 정책 URL은 넣지 않았습니다.

[Google Places 정책·출처 표시](https://developers.google.com/maps/documentation/places/web-service/policies), [Android 위치 권한](https://developer.android.com/develop/sensors-and-location/location/permissions), [키 제한 권고](https://developers.google.com/maps/api-security-best-practices), [키 없는 Maps URL](https://developers.google.com/maps/documentation/urls/get-started)
