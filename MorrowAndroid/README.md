# morrow · 0.7.1 메뉴명 기반 비교

기존 MyApplication과 분리된 새 Android 앱입니다. 코발트·오프화이트·네이비·피치 디자인과 **오늘 / 기록 / 코치** 구조를 사용합니다. 기존 앱 소스·저장소를 변경하지 않습니다. morrow는 작업용 가칭입니다.

2026-10-11 추가: 별도 동의한 목표·기록만으로 ‘이번 식사 선택’을 만들고 Google 업종과 서버에서 연결하는 [메뉴 없는 기록 기반 식당 추천 v1](../myserver/dining/MEAL_GUIDANCE.md)을 제공합니다. 서버·앱 플래그는 기본 비활성이며, 미동의/비활성/생성 실패 때는 아래의 기존 인기순 검색을 유지합니다. 메뉴를 만들어내거나 식당을 영양 점수로 채점하지 않습니다.

0.7.1은 영양정보나 분량이 미공개인 확인 메뉴도 메뉴명으로 비교합니다. ‘메뉴명 기준 참고’ 표시는 영양 수치를 비교한 결과와 구분하며 미공개 숫자를 추정하지 않습니다. 메뉴 자료 미연결·사용 검토 중·유효 비교 참조 없음 안내도 나누었습니다. Google Maps 앱의 메뉴 목록은 Places API의 공개 필드가 아니므로 이번 변경이 해당 메뉴를 자동 수집하는 것은 아닙니다. 공식 메뉴 자료의 출처와 정확한 지점 연결이 먼저 필요합니다.

0.7.0은 주변 식당 검색과 기록 기반 메뉴 비교를 분리합니다. 사용자의 위치와 선택 반경으로 Google 후보를 최대 20곳 조회하고 제공자 인기 순서를 유지합니다. ‘내 기록으로 메뉴 비교’를 직접 누르고 별도 전송 동의를 선택한 경우에만 승인된 공식 메뉴와 식사 기록 요약을 OpenAI에 보냅니다. 선택된 메뉴에 순위와 확인된 근거를 덧붙이되 지도·식당 카드 순서와 공식 영양값을 바꾸지 않습니다. 미동의·자료 미승인·비교 실패 때도 일반 검색을 유지합니다.

메뉴 비교는 서버 반영과 `AI_DINING_ENABLED=true` 설정이 필요하며 기본은 비활성화입니다. 사용 검토 중인 개발용 메뉴는 외부 AI로 보내지 않습니다. [설정 및 검증 범위](../myserver/dining/MENU_COMPARISON.md)를 확인하세요. 기존 8080 서버·MySQL·실제 debug 앱은 이번 작업에서 자동 재시작·변경·설치하지 않습니다.

0.6.4는 현재 선택된 카드가 화면에 보일 때 사진을 자동 표시합니다. 큰 제공자·사진 원본·리뷰 정책 버튼 대신 작은 제공자 이름과 사진 탭으로 출처에 접근합니다. 뒤로 가기는 화살표, 다시 찾기는 검색 반경 행 오른쪽의 새로고침 아이콘입니다. 위치 사용 동의는 이 기기에 기억해 다음 진입부터 설명을 반복하지 않으며, ‘위치 사용 설정’에서 해제할 수 있습니다. 서버·DB·Google 키 변경이나 서버 재시작은 필요하지 않습니다.

앞선0.6.3은 서버가 정상 JPEG를 반환해도 실패하던 Android 응답 타입 판별을 수정했습니다. 해당 수정과 사진의 용량·형식 검사, 세션 격리·메모리 전용 처리·취소 정책은 유지합니다.

## 실제 연결 범위

- 첫 시작 → 회원가입/로그인. 실제 화면에는 예시 데이터 진입 버튼이 없습니다.
- Google 로그인·가입 → 서버 ID token/nonce 검증 → 기존 세션 저장. 신규 회원은 건강정보 설정으로 이동하고, 같은 이메일의 기존 계정은 비밀번호 확인 후에만 연결합니다. [Google 로그인 설정과 검증 범위](GOOGLE_AUTH_SETUP.md)를 확인하세요.
- 실제 인증·토큰 갱신·자동 로그인·로그아웃, 필수 건강정보와 목표 수정.
- 초기 설정은 신체정보·활동량 입력 → 서버 계산 → 하루 칼로리·탄단지·목표 체중 예상 기간 확인 → 명시적 저장. 직접 칼로리를 정할 필요가 없습니다.
- 식사·활동·체중 날짜별 서버 조회·생성·수정·삭제.
- 음식 검색 → 양 입력 → 서버 영양 계산, 수동 영양 입력.
- 운동 검색 → 시간 → 근거 체중과 소모량 추정 → 저장.
- 7일·30일 부드러운 체중 추세와 날짜별 섭취·운동 소모 비교 막대, 기간 합계·기록한 날의 평균 칼로리.
- 코치 탭 하단에 하루 3~5개 오늘의 미션, 기본·맞춤 그룹, 운동·식사·수분·휴식 카테고리, 행동·선정 이유·항목별 완료·지연 시 복구. 작은 완료 버튼은 누를 수 있는 영역을 유지하며 미션 완료는 기록 화면으로 연결하지 않습니다. [개인화 정책과 적용 방법](../myserver/PERSONALIZED_MISSIONS.md)을 확인하세요.
- 운동 추천 → 계획 생성 확인 → 미션 아래 오늘의 운동 체크리스트. 완료 체크 시 계획한 시간으로 서버에 운동 기록·소모량이 저장되고 홈·통계·달력 기록 표시가 갱신됩니다. 계획 생성과 미션 완료는 운동 기록을 만들지 않습니다. 실제 수행 시간이 다르면 기록 탭에서 수정하며 완료 체크로 기록을 다시 삭제하지 않습니다. [API·배포·동작 기준](../README.md#추천-운동--오늘의-운동-체크리스트-2026-10-10)을 확인하세요.
- 목표 대비 실제 열량·탄단지 섭취 게이지, 기록된 운동 소모량을 반영한 남은 섭취 칼로리, 상단 기록 연속 일수, 커스텀 달력·선택·토글·하단 탐색.
- 기록 화면의 최근 7일 날짜줄·월간 달력에 식사·운동·체중 기록 점과 색상 범례 표시.
- 코치 채팅방 생성·삭제, 방별 대화 조회·전송·진행 상태 확인·실패 재시도. 최근 채팅은 화면에 나열하지 않고 ‘새 채팅’ 왼쪽의 목록 버튼에서 팝업으로 열며 목록 선택·삭제·페이지 추가·새로고침을 제공합니다. 이전 버전 대화 진입 버튼은 표시하지 않으며 기존 데이터는 보존합니다.
- 답변의 제목·목록·표를 선택 가능한 텍스트 카드로 표시. 음식·운동·영양소 질문 바로가기.
- 명시적 위치 동의 → 주변 식당 검색 → 한 화면에서 Google 지도·좌우 카드 탐색. **실제 지도 사용은 별도 Google 키 설정이 필요합니다.**
- 별도의 ‘지도/카드’ 페이지나 전환 탭 없이 지도 아래에서 식당을 한 장씩 좌우 스와이프나 이전·다음 버튼으로 살펴봅니다. 현재 카드 순서를 표시하며 지도 마커와 같은 선택 상태를 사용합니다. 지도 미설정·로딩 실패 때도 카드는 이용할 수 있습니다. 긴 메뉴 상세는 세로로 읽되 식당 결과를 세로 목록으로 나열하지 않습니다.
- 주변 식당의 검색 반경을 별도 목록창 대신 화면 안의 한 줄 커스텀 바에서 선택합니다. 100m·300m·500m·1km·1.5km·3km·5km의7단계이며 기본값은1.5km입니다. 움직이는 동안 선택값을 미리 보고 손을 놓을 때 한 번 반영합니다. 키보드·TalkBack 선택도 지원합니다.
- 저장된 목표·오늘 기록·최근 7일 기록을 함께 표시하고, 출처를 확인한 메뉴만 비교합니다. 공식 메뉴 데이터가 없으면 메뉴명·영양값을 생성하지 않고 거리·평점·평가 수를 참고한 식당 후보와 기록 기반 선택 가이드를 표시합니다.
- 식당별 Google 평점·평가 수, 추천 이유와 비교 기준을 표시합니다. 평점·사진·업종을 건강 적합성 점수로 사용하지 않습니다.
- 제공자가 사진과 개별 사진 출처를 제공한 식당은 선택된 카드가 보일 때 자동 표시합니다. 스와이프 미리보기나 화면 밖 카드는 미리 요청하지 않습니다. 실패 후 자동 반복하지 않고 작은 재시도 링크를 제공합니다. 사진을 탭하면 개별 Google Maps 출처, 작은 제공자 이름을 탭하면 프로필에 접근합니다. 사진 로딩 실패는 카드·메뉴를 지우지 않습니다. 사진은 디스크에 저장하지 않고 카드 전환·화면 일시 중지·세션 변경 때 정리합니다. 화면 복귀 시 다시 조회할 수 있으므로 사진 API 비용은 [Google 설정 안내](GOOGLE_MAPS_SETUP.md)를 확인하세요.

저장 완료 전에는 다음 화면으로 이동하지 않습니다. 오류 때 예시 데이터로 대체하지 않습니다. 예시 기록은 실제 계정으로 이관되지 않습니다.

저장 후에는 진행 중이던 이전 조회를 취소하고 최신 기록을 조회합니다. 화면을 다시 시작할 필요가 없습니다. 읽기 연결 오류는 제한적으로 자동 복구하고 기존 화면을 유지합니다. 생성·수정·삭제 요청은 연결 오류 때문에 자동으로 중복 전송하지 않습니다.

## 체중 기록 · 드래그 눈금

0.8.0은 체중 기록의 숫자 입력칸을 커스텀 체중계 눈금으로 바꿉니다. 눈금을 좌우로 밀면 큰 체중 숫자가 바로 바뀌고, 손을 놓으면 0.1kg 단위로 확정합니다. 작은 ±0.1 버튼, 키보드 방향키와 TalkBack 조절도 지원합니다. 세로 스크롤·드래그 취소·다중 터치로는 값이 확정되지 않습니다. 저장/조회 중에는 조절을 비활성화합니다.

수정하려는 원래 기록, 선택 날짜의 실제 기록, 그 날짜보다 엄격히 이전인 최신 기록 순으로 시작 값을 선택합니다. 날짜가 바뀌면 이전 조회를 취소하고 오래된 응답을 무시하며, 사용자가 조절한 값은 늦게 도착한 조회로 덮어쓰지 않습니다. 수정 대상 id와 날짜별 시작 값을 분리하여 기존 POST 날짜별 갱신/PUT 기록 수정 계약을 유지합니다. 기존 소수 둘째 자리 기록은 화면을 여는 것만으로 반올림하지 않습니다.

오늘의 이전 기록이 없으면 마지막으로 확인한 회원 체중을 별도 안내와 함께 사용할 수 있습니다. 과거 날짜에는 현재 체중 캐시를 대신 쓰지 않습니다. 확인할 값이 전혀 없다면 70.0kg을 **기록된 체중이 아닌 시작 눈금**으로 표시합니다. 사용자가 조절하지 않은 채 저장을 누르면 측정한 체중인지 별도로 확인하며, 확인 전에는 저장하지 않습니다. 조회 오류를 예시 기록으로 대체하거나 저장을 자동 재전송하지 않습니다.

기존 `daily-records`, `weights/latest`, 체중 저장 API를 사용합니다. 이 UI 변경에는 서버 재시작이나 DB 변경이 필요하지 않습니다. 최초 프로필 설정의 체중 입력은 이번 변경 범위가 아닙니다.

격리 화면/상태 검사는 `.e2e` 앱에서 `WeightScaleLayoutTest`, `WeightEditorStateTest`로 실행합니다. 실제 계정·GPS·Google·AI 없이 합성 자료를 사용합니다. 기존 `ConnectedJourneyTest`는 별도 18090 H2 서버와 임시 계정으로 눈금 선택 후 저장·재조회도 검증합니다. 실제 사용자 앱/DB로 이 자동 검사를 실행하지 마세요.

2026-10-06 검증: 단위 검사 234개, 화면/상태 검사 23개, H2 연결 시나리오 1개가 모두 통과했습니다. 연결 검사에서 이전 날짜의 71.2kg을 시작 값으로 불러온 뒤 71.4kg으로 조절·저장하고 화면 재조회까지 확인했습니다. 320dp/큰 글씨, 드래그 취소, 세로 스크롤, 날짜별 조회 응답과 소수 둘째 자리 보존도 검사했습니다. debug/e2e APK 빌드 성공, lint 오류 0개·기존 경고 12개입니다. 실제 MySQL에는 검증 기록을 저장하지 않았습니다.

## 식사 검색 · 기존 기록 보존

2026-10-07 변경은 검색 결과에서 음식명만 같아 보이던 항목을 기준량·단위·kcal·탄단지로 구분합니다. 미공개 값은 `미확인`으로 표시하며 0으로 대신하지 않습니다. 서버의 유효 단위는 사용하되 ‘고형 음식 기준으로 단위 표기 보정’ 같은 내부 검수 문구는 선택 화면·확인창에 표시하지 않습니다. 단위 정책의 출처와 한계는 [서버 정정표·대표화 정책](../README.md#검수-단위-표기와-검색-대표화-적용-2026-10-07)을 확인하세요.

새 음식을 선택하면 양수인 `servingWeight`(데이터의 기본 중량)를 섭취량의 기본값으로 넣습니다. 기본 중량이 없거나 유효하지 않으면 양수인 `baseAmount`를 사용하며, 둘 다 없으면 빈칸으로 둡니다. 임의의 100g이나 추정 1인분을 만들지 않습니다. 기본값은 사용자가 먹은 양에 맞게 수정할 수 있습니다. 표시된 kcal·탄단지는 여전히 기준량(예: 100g)의 영양값이며 기본 중량과 혼동해 계산하지 않습니다. ml 음식에는 제공된 ml 양을 사용하고 g/ml 수치 변환은 하지 않습니다.

음식이나 단위를 바꾸면 이전 섭취량을 새 기준에 그대로 적용하지 않고 선택한 음식의 기본 중량으로 다시 설정합니다. 같은 현재 항목을 반복 선택하면 사용자가 입력한 양을 유지합니다. 기존 식사 기록을 처음 열면 원래 양·단위·영양 기준을 유지합니다. 검색 항목을 다시 선택하면 기존 기록과 현재 기준을 비교하는 확인창을 표시하고, 승인한 뒤에만 새 음식의 기본 중량을 넣어 `useCurrentMaster=true`로 저장합니다. 승인만으로 저장하지 않으며 취소하면 기존 기준을 유지합니다. 단순 날짜·식사 시간 변경은 기존 영양값을 바꾸지 않습니다. 같은 기록의 양 변경은 저장된 영양값을 비례 계산하므로 현재 카탈로그에서 새로 계산한 값과 반올림 차이가 있을 수 있습니다.

검색/직접 입력 전환 때 이전 양과 수동 영양값을 무조건 이어 쓰지 않으며, 취소한 검색의 늦은 응답으로 선택 화면이 바뀌지 않습니다. 긴 영양 설명은 커스텀 선택창에서 줄바꿈하고 스크롤해 확인할 수 있습니다. 기존 API 주소·인증·식사 시간 계약은 유지합니다.

앞선 단위 정정·검색 대표화 정책의 적용에는 새 Spring 코드로 재시작과 최신 Android 실행이 모두 필요합니다. **이번 기본 중량·문구 변경만은 Android 업데이트로 반영되며 서버 재시작·DB 변경이 필요하지 않습니다.** 실제 debug 앱의 데이터·로그인·사용자 DB는 변경하지 않았습니다. 자동 화면 검사는 별도 `.e2e` 앱과 합성 자료만 사용합니다. `FoodEditorStateTest`, `FoodSearchLayoutTest`, `WeightEditorStateTest`는 서버·실제 계정 없이 편집 상태와 선택창을 검사합니다.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.injected.androidTest.uninstallIncompatibleApks=false \
  -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.FoodEditorStateTest,com.daniel.health.morrow.FoodSearchLayoutTest,com.daniel.health.morrow.WeightEditorStateTest
```

2026-10-07 기본 중량·문구 후속 검증: Android 단위 254개·격리 기기 26개(식사 편집 12·음식 선택창 3·체중 편집 11) 통과, 실패·오류·건너뜀 0개입니다. 제공 중량 우선·누락/잘못된 중량의 기준량 대체·이전 양 보존·새 선택 기본량 설정·내부 보정 안내 미표시를 검사했습니다. 320dp·1.8배 글씨에서 긴 음식명·기준량·탄단지의 줄바꿈, 20개 검색 항목 전체 스크롤·마지막 항목 선택, 긴 확인/취소 버튼도 확인했습니다. 확인 승인 후 상태는 Editor 검사이며 실제 ConfirmSheet에서는 취소·레이아웃을 검사했습니다. 큰 글씨는 검사 전용 화면 문맥에만 적용했고 기기의 전역 설정을 바꾸지 않았습니다. 시스템 내비게이션 영역·실제 사용자 계정 전체 시나리오 검증을 뜻하지 않습니다. debug/e2e/검사 APK 빌드와 lint 성공(오류 0·기존 경고 12개), 새 debug APK는 자동 설치하지 않았습니다. 서버 코드와 데이터는 이번 후속 수정에서 변경하지 않아 서버 검사를 다시 실행하지 않았습니다.

### 섭취량별 영양 미리보기

식사 편집 화면은 섭취량을 바꾸면 열량·탄수화물·단백질·지방의 수치와 커스텀 가로 게이지를 바로 갱신합니다. 검색 음식은 키보드가 비교를 가리지 않도록 카드를 섭취량 입력칸 위에 배치하고, 직접 입력은 전체 영양값 입력 뒤에 표시합니다. 숫자 입력칸이나 화면 전체를 재생성하지 않아 입력 포커스·커서를 유지합니다. 기록 편집 화면의 뒤로 가기는 공통 화살표 아이콘이며, ‘입력한 양에 맞춰 서버에서 영양소를 계산해요’ 문구는 제거했습니다.

비교하는 것은 **이번 식사와 회원의 하루 목표**이며 오늘 누적 섭취량·남은 허용량이 아닙니다. 열량은 저장된 `dailyCalorieGoal`, 탄단지는 기존 초기 설정의 칼로리 배분(50%/20%/30%, g당 4/4/9kcal, 소수 첫째 자리 반올림)을 사용하는 앱 계획 참고값입니다. 의학적 권장량이나 개인별 영양 처방으로 표시하지 않습니다. 건강정보 설정이 완료되지 않았거나 목표를 확인할 수 없으면 목표 미설정으로 표시하고 임의의 2,000kcal를 넣지 않습니다. 목표 대비 수치는 100%를 넘어도 그대로 표시하되 게이지 채움만 끝에서 멈춥니다.

신규 검색 음식은 `baseAmount`의 영양정보를 입력한 양에 비례 계산합니다. kcal는 서버와 같은 두 단계 반올림(영양 계산 소수 둘째 자리 → 저장 kcal 정수)을 사용합니다. 기존 기록은 저장 당시 영양정보로 계산하고, 같은 양이면 저장값을 유지합니다. 현재 음식을 명시적으로 재선택한 뒤에만 새 기준을 사용합니다. 직접 입력한 영양값은 섭취량 전체의 값이므로 양을 바꿔도 임의로 다시 비례 계산하지 않습니다. 빈 입력·잘못된 양·미공개 영양값은 `—`, 확인된 0은 `0`으로 구분합니다. 저장 요청의 검증과 서버 계산은 그대로 유지합니다.

입력 중 서버 요청은 추가하지 않습니다. 같은 로그인 세션의 최신 캐시 프로필을 읽으며 화면 복귀 시 다시 반영합니다. 다른 기기에서 변경한 목표의 즉시 동기화를 보장하는 기능은 아닙니다. 세션이 교체·만료되면 이전 편집 내용에 새 계정 목표를 연결하지 않습니다. 이번 변경은 새 Android 앱에 한정되며 기존 앱·서버·DB 수정이나 실행 중 서버 재시작을 요구하지 않습니다.

2026-10-07 최종 검증: Android 단위 275개·격리 기기 37개(식사 편집 상태 15·음식 선택창 3·체중 편집 상태 11·영양 카드 4·실제 식사 편집 Activity 4)가 모두 통과했습니다. 실패·오류·건너뜀은 0개입니다. 기준량/저장 스냅샷/직접 입력 계산, 미확인/0 구분, 100% 초과 수치와 막대 픽셀, 명시적 현재 기준 재선택, 화면 회전 후 값 보존과 같은 세션 목표 변경을 검사했습니다. 320dp·1.8배 글씨에서 모든 영양 행을 완전히 스크롤해 읽을 수 있고, 정상 글씨 카드는 약 343dp 높이입니다. 실제 Activity의 메모리 전용 세션으로 입력량을 바꾸면서 동일한 입력칸·카드·커서·포커스가 유지되는지 확인했습니다. 선택적 캡처에서는 실제 키보드 위의 전체 입력칸·열량 행·막대 영역을 검사하고 네 가지 게이지가 함께 보이는 픽셀도 대조했습니다. 큰 글씨는 검사 화면 문맥에만 적용했습니다. debug/e2e/검사 APK 빌드 성공, lint 오류 0개·기존 경고 12개이며 새 경고는 없습니다. 실제 계정·HTTP·MySQL·GPS·Google·AI를 사용하거나 기존 앱의 로그인·기기 설정을 변경한 검증은 아닙니다. 새 debug APK는 자동 설치하지 않았고 서버 검사는 재실행하지 않았습니다.

```sh
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.injected.androidTest.uninstallIncompatibleApks=false \
  -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.FoodEditorStateTest,com.daniel.health.morrow.FoodSearchLayoutTest,com.daniel.health.morrow.WeightEditorStateTest,com.daniel.health.morrow.FoodNutritionPreviewLayoutTest,com.daniel.health.morrow.remote.FoodEditorPreviewJourneyTest
```

합성 화면 캡처는 선택적으로 `-Pandroid.testInstrumentationRunnerArguments.foodNutritionScreenshots=true`를 추가합니다. 해당 옵션은 키보드 표시와 실제 가시 영역도 검사하며, 기기의 키보드 설정을 자동 변경하지 않습니다. 캡처는 `.e2e` 앱의 임시 검증용 파일이고 저장소에 포함하지 않습니다.

### 홈 · 하루 탄단지 목표와 게이지

홈의 오늘 기록은 **탄수화물·단백질·지방 세 칸을 가로 한 줄**에 배치합니다. 각 칸에는 오늘 누적 섭취량, 작은 회색 하루 목표량과 짧은 커스텀 막대 게이지를 표시합니다. `120.35 / 250 g`처럼 끝의 g는 두 값에 공통으로 적용하며, 설명용 하단 문구는 제거해 높이를 줄였습니다. 좁은 화면이나 큰 글씨에서도 세 영양소는 가로로 유지하고, 필요하면 각 칸 안에서만 숫자와 목표량을 줄바꿈합니다. 세 막대는 같은 높이에 나란히 정렬합니다. 확인된 0과 누락된 값 `—`는 구분하며, 목표 미설정 때에는 섭취량에 g를 직접 붙이고 `목표 미설정`을 표시합니다. 목표를 넘으면 실제 섭취 숫자를 그대로 유지하고 게이지 채움만 100%에서 멈춥니다.

목표는 회원의 저장된 하루 칼로리와 기존 초기 설정의 50%/20%/30% 배분을 사용하는 앱 계획값이며 의학적인 섭취 허용 한도가 아닙니다. `DailyNutritionTargets`를 홈과 식사 미리보기가 공유하므로 화면별 목표 계산이 달라지지 않습니다. 홈은 서버의 `nutritionSummary` 누적값을 그대로 사용하고, 식사 편집은 입력 중인 한 끼만 계산합니다. 기존 기록 저장 후 재조회와 회원 목표 갱신에 따라 화면을 다시 그리며 추가 API 요청이나 서버·DB 변경은 필요하지 않습니다.

2026-10-07 앞선 세로형 홈 검증: 전체 Android 단위 295개와 격리 기기 14개(홈 영양 행 4·식사 영양 카드 4·식사 편집 Activity 4·상태 응답 보호 2)가 모두 통과했습니다. 실패·오류·건너뜀 0개, debug/e2e/검사 APK 빌드 성공, lint 오류 0개·기존 경고 12개입니다. 320dp에서 작은 회색 목표량의 인접 배치와 기준선, 1.8배 글씨의 줄바꿈·전체 행 스크롤 가시성, 긴 수치·0·미확인·목표 미설정·목표 초과와 50%/100%/초과 게이지 픽셀을 검사했습니다. 홈 화면 구성요소 검사는 합성 기록/회원 자료를 사용하는 검사 전용 화면이며 실제 로그인·저장·HTTP·MySQL 전체 시나리오를 뜻하지 않습니다. 기존 식사 입력의 같은 세션 목표 반영과 포커스/값 보존도 다시 검사했습니다. 실제 debug 앱은 설치하지 않았고, 별도 `.e2e`와 검사 APK만 데이터 보존 덮어 설치하여 선택한 검사를 직접 실행했습니다. 서버·사용자 DB·기기 전역 설정은 변경하지 않았습니다.

2026-10-07 가로형 후속 검증: 단위 295개와 동일한 격리 기기 14개를 다시 실행해 모두 통과했습니다(실패·오류·건너뜀 0). debug/e2e/검사 APK 빌드 성공, lint 오류 0개·기존 경고 12개입니다. 검사 화면을 실제 홈과 같은 바깥 20dp/카드 16dp 여백으로 맞추고, 320dp에서 가로 세 칸·동일 너비·목표량 인접 배치·6dp 막대와 일반 글씨 구성요소 높이 85dp 이하를 확인했습니다. 1.8배 글씨와 긴 값에서도 영양소가 세로 목록으로 바뀌지 않고, 각 칸 안에서만 줄바꿈하며 모든 막대가 같은 높이에 정렬되는지 검사했습니다. 0·미확인·목표 미설정·초과와 기존 식사 입력 회귀 검사도 유지합니다. 합성 화면 캡처를 대조했으며 실제 사용자 앱·계정·서버·DB·기기 전역 설정은 변경하지 않았습니다. 새 debug APK는 자동 설치하지 않았습니다.

관련 격리 검사를 다시 실행하려면 다음을 사용합니다. 홈 합성 캡처는 선택적으로 `-Pandroid.testInstrumentationRunnerArguments.homeMacroScreenshots=true`를 추가하며 저장소에는 포함하지 않습니다.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.injected.androidTest.uninstallIncompatibleApks=false \
  -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.HomeMacroIntakeLayoutTest,com.daniel.health.morrow.FoodNutritionPreviewLayoutTest,com.daniel.health.morrow.remote.FoodEditorPreviewJourneyTest,com.daniel.health.morrow.LiveStateGuardTest
```

### 홈 · 운동 소모량을 반영한 남은 칼로리

남은 섭취 칼로리는 **저장된 하루 목표 − 오늘 섭취 칼로리 + 오늘 기록된 운동 소모 칼로리**로 표시합니다. 예를 들어 2,000 − 1,500 + 300이면 `남은 섭취 800 kcal`와 작은 회색 `운동 소모 300 kcal 반영`을 보여줍니다. 운동 소모량이 실제 0인 날은 기존 목표−섭취 계산과 같으며 추가 설명 줄을 숨깁니다. 계산 결과가 0이면 그대로 0을 표시하고, 음수이면 그 절댓값을 `200 kcal 초과`처럼 표시합니다.

홈의 `todayRecord.nutritionSummary.totalCalories`와 `todayRecord.exerciseSummary.totalCaloriesBurned`를 한 번씩 사용합니다. 과거 선택 날짜나 최근 기간 합계는 사용하지 않으며, 음식 섭취 기록에서 운동값을 빼거나 기본 목표·탄단지 목표를 수정하지 않습니다. 원형 게이지는 여전히 실제 섭취량/기본 하루 목표를 비교하고, 운동을 반영한 남은 칼로리는 그 아래에 별도로 표시합니다. 운동 생성·수정·삭제 후 기존 기록 재조회에서 같이 갱신하므로 새 API나 추가 조회는 필요하지 않습니다. 이 계산은 기록된 운동값을 사용하는 앱 계획용 표시이며 의학적인 섭취 허용 한도가 아닙니다.

누락되거나 잘못된 칼로리는 0으로 대신하지 않습니다. 목표를 확인할 수 없으면 `목표 미설정`, 섭취·운동 값이 미확인이면 `칼로리 기록 미확인`으로 표시합니다. 운동값만 확인된 상태에서는 알려진 값만 표시하고 계산에 반영했다고 안내하지 않습니다. 합계 계산은 정수 덧셈 범위를 넘더라도 넘치지 않게 처리합니다. 기존 서버의 일일 응답 계약·DB·실행 중 서버는 변경하지 않습니다.

2026-10-08 검증: 전체 단위 테스트 **312개 통과**, `lintDebug` 오류 0개(기존 경고 12개), debug·격리 e2e·e2e AndroidTest APK 빌드 성공. 격리 패키지에서 `HomeCalorieBalanceLayoutTest` 3개 + `HomeMacroIntakeLayoutTest` 4개 + `LiveStateGuardTest` 2개, 총 **9개 통과**. 새 화면 검사는 합성 일일 응답으로 정상/0/초과/미확인 상태, 운동 설명의 갱신, 320dp·글꼴 배율 1.8에서 잘림과 기존 가로형 영양소 배치 유지를 확인합니다. 실제 계정의 운동 기록 저장이나 HTTP·MySQL End-to-End 검증과는 구분합니다. 본 앱은 재설치하지 않았으며 데이터 삭제·실행 중 서버 재시작도 하지 않았습니다.

단위 테스트·정적 검사는 `./gradlew --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`로 실행합니다. 격리 빌드는 별도로 `./gradlew --offline :app:assembleE2e :app:assembleE2eAndroidTest -PmorrowTestBuildType=e2e`를 사용합니다. 격리 APK만 설치한 뒤 아래 명령으로 선택 검사를 재현할 수 있습니다.

```bash
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.HomeCalorieBalanceLayoutTest,com.daniel.health.morrow.HomeMacroIntakeLayoutTest,com.daniel.health.morrow.LiveStateGuardTest \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

### 기록 달력 · 날짜별 기록 표시

최근 7일 날짜줄과 `날짜 선택` 월간 달력에서 날짜 아래의 작은 점으로 **식사(갈색)·운동(청록)·체중(파랑)** 기록 여부를 보여줍니다. 점의 자리는 항상 식사→운동→체중 순서로 고정하고, 선택 날짜의 파란 배경에서는 밝은 점을 사용합니다. 범례를 함께 표시하며, 화면 읽기에는 해당 날짜의 실제 기록 종류와 선택 상태를 설명합니다. 점은 별도 버튼이 아니며 날짜 전체가 하나의 48dp 이상 선택 영역입니다.

기존 `GET /api/members/{memberId}/records/calendar?startDate=...&endDate=...`의 `hasFood`·`hasExercise`·`hasWeight`를 사용합니다. 음식·운동의 열량이 0이어도 기록이 존재하면 점을 표시하고, 수치로 기록 여부를 추측하지 않습니다. 최근 7일은 월·연도 경계를 포함한 범위 한 번, 월간 달력은 각 월의 처음~마지막 날짜 범위 한 번으로 조회합니다. 월 안의 날짜 선택은 추가 조회 없이 표시를 유지하며 적용 버튼에서만 기록 화면의 날짜가 변경됩니다. 미래 날짜는 선택할 수 없고 기록 점도 표시하지 않습니다.

저장·수정·삭제 및 화면 새로고침·앱 복귀 후 최근 표시를 새로 조회합니다. 월간 달력도 열 때마다 새로 읽으며, 월 이동·닫기·화면 종료 시 이전 요청을 취소하고 늦은 응답을 무시합니다. 조회 실패·잘못된 응답은 `기록 표시 미확인`으로 구분하고 다시 확인할 수 있습니다. `기록 없음`은 해당 범위를 정상 조회한 경우에만 사용합니다. 기록 편집 화면의 날짜 전용 선택은 기존대로 네트워크 요청 없이 동작합니다. 서버 API·MySQL·실행 중 서버는 변경하지 않습니다.

2026-10-08 검증: 전체 Android 단위 **339개 통과**, 격리 에뮬레이터 **17개 통과**(달력 6·화살표 2·상태 가드 2·칼로리 잔여량 3·가로 영양소 4), `lintDebug` 오류 0개·기존 경고 12개, debug/e2e/AndroidTest APK 빌드 성공. 기록 종류 8조합·선택 색상·화면 읽기·월/연도/윤년 경계·늦은 응답·실패/재시도·닫기·미래 날짜·320dp 및 글꼴 배율 1.8을 확인했습니다. 달력은 기존 336dp 최소 너비를 유지하므로 좁은 화면에서는 날짜 영역을 좌우로 이동할 수 있습니다. 일반/큰 글씨 합성 캡처도 확인했습니다. 기존 서버 `CalendarSummaryIntegrationTest` **6개 통과**: 테스트 JVM에 H2 메모리 DB를 명시하고 음식·운동 마스터 데이터 가져오기 및 외부 AI를 비활성화했습니다. 실제 계정·HTTP·MySQL End-to-End 검증은 아니며, 본 앱 재설치·데이터 삭제·운영 서버 재시작은 하지 않았습니다.

앞 절과 동일하게 debug 검사와 e2e 빌드를 분리한 뒤, 격리 패키지에서 아래 선택 검사를 실행할 수 있습니다.

```bash
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.ui.CalendarRecordDotsLayoutTest,com.daniel.health.morrow.CalendarNavigationIconTest,com.daniel.health.morrow.LiveStateGuardTest,com.daniel.health.morrow.HomeCalorieBalanceLayoutTest,com.daniel.health.morrow.HomeMacroIntakeLayoutTest \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

### 통계 · 체중 곡선과 칼로리 비교

`최근 7일`·`최근 30일` 통계는 두 카드로 표시합니다. 체중 카드는 마지막 측정값·측정일·기간의 처음 기록 대비 변화량과 부드러운 곡선을 보여줍니다. 점은 실제 측정한 날짜에만 표시하며, 중간의 빈 날짜는 앞뒤 기록을 연결합니다. 곡선은 실제 두 측정값 사이를 벗어나지 않도록 제한하고, 처음·마지막 기록 바깥의 빈 날짜에는 선을 연장하지 않습니다. 연결선은 시각적인 추이이며 빈 날짜의 체중을 생성하거나 저장하지 않습니다. 기록이 한 개면 점만, 없으면 `체중 기록 없음`을 표시합니다.

칼로리 카드는 같은 날짜의 **섭취(파랑)·기록된 운동 소모(청록)** 막대를 나란히 배치합니다. 두 막대는 0부터 시작하는 공통 kcal 눈금을 사용합니다. 기간 합계와 색상 범례를 함께 표시하며, 막대를 누르면 선택한 날짜의 정확한 두 값을 볼 수 있습니다. 키보드 좌우 이동과 화면 읽기의 이전·다음 날짜 선택도 지원합니다. 운동 소모는 저장된 운동 기록의 합계이고 기초대사량이나 하루 총에너지 소비량이 아닙니다. 기존 `기록일 평균` 카드도 유지합니다.

기존 `GET /api/members/{memberId}/statistics?startDate=...&endDate=...`의 `weights`·`dailyCaloriesIntake`·`dailyCaloriesBurned`를 날짜로 정렬합니다. 선택 기간과 응답 기간이 다르거나 값·날짜·중복이 잘못된 응답은 그래프에 사용하지 않습니다. 서버가 반환한 실제 0은 0으로 유지하고, 빠진 칼로리는 `미확인`으로 구분합니다. 기간의 모든 날짜가 확인된 경우에만 합계를 표시합니다. 칼로리 기록이 모두 확인된 0일 때만 그래프 중앙에 `0 kcal`를 표시합니다. 서버 API·DB·실행 중 서버는 변경하지 않습니다.

2026-10-08 검증: 전체 Android 단위 **369개 통과**, 격리 에뮬레이터 **21개 통과**(통계 6·달력 6·상태 가드 2·홈 남은 칼로리 3·가로 영양소 4), debug/e2e/AndroidTest APK 빌드 성공, `lintDebug` 오류 0개·기존 경고 12개입니다. 날짜 정렬·윤년/연도 경계·기간 불일치·숫자/중복 검증, 빠진 체중의 연결·측정 점 유지·곡선의 과도한 굴곡 방지, 동일 kcal의 동일 막대 높이·0/미확인 구분·작은 값의 정확한 눈금·터치/키보드/화면 읽기 날짜 선택을 검사했습니다. 실제 화면 구성요소를 320dp/일반·1.8배 글씨에서 검사하고 7일·30일 차트와 선택 날짜 상세 행의 합성 캡처를 대조했습니다. 달력 닫힘 회귀 검사는 Android의 비동기 닫힘 콜백을 기다린 뒤 요청 취소 여부를 확인하도록 보완했으며, 앱의 달력 동작은 변경하지 않았습니다. 기존 백엔드 통계 계약 검사 **3개 통과**: 테스트 JVM의 H2 메모리 DB에서 날짜별 식사·운동 합계, 빈 기간의 0 시계열, 삭제한 체중의 통계 제외를 확인했습니다. 이는 실제 계정·HTTP·MySQL End-to-End 검증이 아니며 본 앱 설치·데이터 삭제·운영 서버 재시작·기기 전역 설정 변경은 하지 않았습니다.

debug 검사와 e2e 빌드는 앞 절처럼 분리합니다. 격리 e2e/검사 APK를 설치한 뒤 아래 선택 검사로 차트와 기존 홈·달력 상태를 확인할 수 있습니다. 선택적 `statisticsChartsScreenshots=true`는 합성 7일·30일/320dp/일반·큰 글씨 화면을 `.e2e` 앱의 임시 파일에 저장합니다. 캡처는 실제 계정의 기록이 아니며 저장소에 포함하지 않습니다.

```bash
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.ui.StatsChartsLayoutTest,com.daniel.health.morrow.ui.CalendarRecordDotsLayoutTest,com.daniel.health.morrow.LiveStateGuardTest,com.daniel.health.morrow.HomeCalorieBalanceLayoutTest,com.daniel.health.morrow.HomeMacroIntakeLayoutTest \
  -e statisticsChartsScreenshots true \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

### 운동 · 활동 시간 입력 시 자동 소모 칼로리 표시

운동 검색 결과를 선택하고 활동 시간(1~1,440분의 정수)을 입력하면 별도 계산 버튼 없이 `예상 소모 칼로리` 카드가 갱신됩니다. 빠른 연속 입력은 250ms 동안 합쳐 마지막 유효 입력만 계산합니다. 날짜·운동·시간·입력 방식 변경은 이전 요청을 취소하고 늦은 응답을 무시합니다. 빈 값·잘못된 시간·미확인 응답은 `— kcal`로 표시하며 0으로 대신하지 않습니다. 실제 서버가 반환한 0은 `0 kcal`로 표시합니다. 직접 입력은 기존 수동 칼로리 입력을 유지합니다.

기존 `POST /api/members/{memberId}/exercises/estimate`를 그대로 사용합니다. 요청은 `date`·`exerciseMasterId`·`durationMinutes`만 포함하며 체중 선택과 계산은 서버가 수행합니다. 미리보기는 기록을 저장하지 않고 실제 저장은 기존 from-master API가 다시 계산합니다. 체중 선택의 후속 보완은 다음 절을 따릅니다.

미리보기 상태와 저장 상태를 분리하고 결과 카드만 갱신하여 입력칸·포커스·커서를 유지합니다. 계산 중에도 입력·저장이 가능하며, 저장/삭제 시작·화면 중단/종료 시 미리보기만 취소합니다. 저장 실패 후에는 미리보기를 자동으로 재개합니다. 회전 후 입력값을 유지하며 다시 계산합니다. 체중 기록 없음·네트워크 오류는 미리보기 안내로 표시하고, 인증 만료/교체 세션은 기존 로그인 전환을 따릅니다.

2026-10-08 검증: 전체 단위 **402개 통과**(자동 미리보기 30개·estimate API 계약 3개 포함), 격리 기기 **35개 통과**(운동 실제 편집 화면 5·식사 실제 편집 화면 4·식사 상태 15·체중 상태 11), debug/e2e/AndroidTest 빌드 성공, lint 오류 0개·기존 경고 12개입니다. 입력 자동 갱신·커서/입력칸 객체 유지·연속 입력 합치기·빈/잘못된 시간·회전·미리보기 실패·저장 실패 후 재개를 검사했고 합성 화면 캡처도 확인했습니다. 단위 계약은 로컬 mock 서버, 기기 검사는 메모리 세션/합성 계산 응답만 사용하므로 실제 계정·HTTP·MySQL End-to-End 검증과는 구분합니다. 실제 사용자 앱 재설치·사용자 데이터 삭제·실행 중 서버 재시작은 하지 않았습니다. 기존 연결 여정 테스트도 계산 버튼 클릭 없이 자동 결과를 기다리도록 수정했지만 이번 작업에서는 해당 전체 연결 여정을 실행하지 않았습니다.

격리 빌드 후 `.e2e` 및 검사 APK만 설치하고 아래 검사를 실행할 수 있습니다. 선택적 `-e exercisePreviewScreenshots true`는 합성 캡처를 `.e2e` 앱의 임시 파일에 저장하며 저장소에 포함하지 않습니다.

```bash
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.remote.ExerciseEditorPreviewJourneyTest,com.daniel.health.morrow.remote.FoodEditorPreviewJourneyTest,com.daniel.health.morrow.FoodEditorStateTest,com.daniel.health.morrow.WeightEditorStateTest \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

### 운동 · 체중 기록이 없는 날짜의 계산과 입력 복구

초기 설정의 현재 체중은 별도 Member 체중 필드가 아닌 일반 `WeightRecord`로 저장됩니다. 따라서 목표 체중이나 앱의 캐시를 실제 측정값으로 대신 사용하지 않고, 서버의 미리보기·운동 생성·수정 공통 계산 경로에서 다음 순서를 적용합니다.

1. 운동일 당일 체중, 없으면 가장 최근 이전 체중을 사용합니다.
2. 이전 기록이 없으면 운동일 이후부터 서버의 실제 오늘(Asia/Seoul)까지 가장 이른 체중을 사용합니다. 초기 설정 체중도 이 범위에 포함될 수 있습니다. 과거 기록이 있으면 더 가까운 이후 기록이 있어도 기존 과거 기준을 우선 유지합니다. 새 fallback 조회는 오늘 이후에 입력된 체중을 사용하지 않습니다.
3. 사용할 체중이 없으면 422 `EXERCISE_WEIGHT_REQUIRED`를 반환합니다. 운동 화면의 `체중 기록하기`로 같은 날짜의 체중 눈금 화면을 열고, 사용자가 직접 확인·저장한 뒤 원래 운동 화면으로 돌아와 다시 계산합니다. 운동·활동 시간은 유지하며 체중 입력을 취소하면 아무 기록도 생성하지 않습니다. 기본 70.0 kg 시작 눈금을 실제 기록으로 자동 저장하지 않습니다.

estimate 응답에 `bodyWeightRecordedDate`와 `bodyWeightSource`(`SAME_DAY`·`PREVIOUS_RECORD`·`NEXT_RECORD`)를 추가하여 사용한 측정일·체중을 표시합니다. 이후 체중으로 대체한 경우 이유를 함께 안내합니다. 날짜의 실제 오늘 기준은 서버가 검증하고, Android는 기기 시간대의 오늘로 정상 응답을 다시 거부하지 않습니다. 두 메타데이터가 모두 없는 이전 서버 응답은 기존 체중 안내로 표시하며 부분·잘못된 메타데이터는 계산 완료로 표시하지 않습니다. 일반 422·네트워크 오류에는 체중 입력 버튼을 표시하지 않습니다.

체중 기록 후 자동 재계산은 화면에 돌아왔을 때 수행합니다. 화면 중단 시 미리보기를 취소하고, 숨겨진 화면에서 저장 실패가 도착해도 계산 요청을 다시 시작하지 않습니다. 기존 저장 운동의 `bodyWeightUsed`·`metSnapshot`·`caloriesBurned`는 유지하며 이후 체중 수정·삭제로 과거 저장값을 재계산하지 않습니다. 운동의 측정일 메타데이터는 미리보기 응답에만 추가하고 과거 저장 기록의 출처를 새로 추정하지 않습니다.

API 주소·DB 스키마·하루 하나의 체중 제약·직접 입력 운동은 그대로입니다. **이 보완을 실제 앱에 적용하려면 Spring 서버를 새 코드로 다시 실행하고 Android 앱도 다시 빌드·실행해야 합니다.** 실행 중인 사용자 서버를 자동 재시작하거나 실제 DB/앱 데이터를 삭제하지 않습니다.

2026-10-08 검증: Android 전체 단위 **418개 통과**, 격리 에뮬레이터 **40개 통과**(체중 복구 실제 화면·HTTP 4·운동 편집 6·식사 편집 4·식사 상태 15·체중 상태 11), debug/e2e/AndroidTest APK 빌드 성공, lint 오류 0개·기존 경고 12개입니다. 복구 화면 검사는 `.e2e` 패키지에서 127.0.0.1 임시 MockWebServer와 메모리 세션만 사용합니다. 실제 체중 화면·확인창·POST·Activity 결과 복귀·312 kcal 재표시, 취소 시 무저장·입력 유지, 이후 체중 날짜·이유 표시와 일반 422 CTA 숨김을 확인했습니다. 합성 화면 캡처는 실제 계정의 기록이 아닙니다. Backend 관련 **31개 통과**(정책 단위 7·칼로리 계산 4·서비스 통합 11·HTTP 통합 8·일일 기록/통계/HealthSummary 회귀 1): 별도 검사 JVM의 H2 메모리 DB, 비활성 CSV 가져오기·AI로 실행했습니다. 실제 사용자 서버·MySQL·Google·AI End-to-End 검사와 구분하며 본 앱 설치·데이터 삭제·사용자 서버 재시작은 하지 않았습니다.

일반 debug 단위/lint 빌드와 `-PmorrowTestBuildType=e2e` 검사 빌드는 별도 실행합니다. `.e2e` 및 검사 APK만 설치한 뒤 아래로 재현할 수 있습니다. 선택적 `-e exerciseWeightRecoveryScreenshots true`는 합성 캡처를 검증용 앱의 임시 파일에 저장하며 저장소에 포함하지 않습니다.

```bash
adb shell am instrument -w -r \
  -e class com.daniel.health.morrow.remote.ExerciseWeightRecoveryJourneyTest,com.daniel.health.morrow.remote.ExerciseEditorPreviewJourneyTest,com.daniel.health.morrow.remote.FoodEditorPreviewJourneyTest,com.daniel.health.morrow.FoodEditorStateTest,com.daniel.health.morrow.WeightEditorStateTest \
  com.daniel.health.morrow.e2e.test/androidx.test.runner.AndroidJUnitRunner
```

## 실행

Android Studio에서 **이 MorrowAndroid 디렉터리**를 열고 app의 debug를 실행하세요.

| 빌드 | 패키지 | 서버 |
| --- | --- | --- |
| debug | com.daniel.health.morrow | http://10.0.2.2:8080/ 기본 |
| e2e | com.daniel.health.morrow.e2e | http://10.0.2.2:18090/ 고정, 격리 검증만 |
| release | com.daniel.health.morrow | 별도 실제 HTTPS 주소 설정 필요 |

**자동 목표 계산 API·채팅방 API와 선택적 프로필 체중 계약을 적용하려면 Spring 서버를 새 코드로 재시작해야 합니다.** 자동 목표 기능은 DB 스키마를 바꾸지 않습니다. 이전 채팅방 기능에는 nullable `chat_conversations.room_title` 컬럼이 필요합니다. 실행 중이던 8080 서버나 실제 MySQL은 임의로 변경하지 않았습니다. [Google 설정과 서버 반영 안내](GOOGLE_MAPS_SETUP.md)를 확인하세요.

```sh
./gradlew :app:assembleDebug
./gradlew :app:assembleDebug -PmorrowApiBaseUrl=http://192.168.0.10:8080/
./gradlew :app:assembleRelease -PmorrowProductionUrl=https://your-api.example/
```

뒤의 두 주소는 설정 예시입니다. 실기기는 에뮬레이터 전용 10.0.2.2 대신 개발 PC 주소가 필요합니다. 서버 루트 URL에 /api/를 붙이지 않습니다. HTTP는 debug의 로컬·사설 주소만 허용합니다. release 기본 https://api.invalid/는 배포 주소가 아니므로 반드시 실제 HTTPS 주소를 지정해야 합니다.

APK: app/build/outputs/apk/debug/app-debug.apk

JDK 17 / Java 11 소스 / Android Views·XML / 최소 API 26 / 컴파일·대상 API 37 / Gradle 9.5.0 / AGP 9.3.1. JAVA_HOME과 SDK는 환경에 맞춰 설정합니다.

## 데이터와 보안

새 앱 전용 저장소에 토큰·프로필을 Android Keystore AES-GCM으로 암호화합니다. 암호화 문맥이 서버 주소와 연결되어 다른 주소에서 이전 세션을 재사용하지 않습니다. 비밀번호는 디스크·화면 복원 Bundle·로그에 저장하지 않습니다. 백업·기기 이전에서 앱 데이터를 제외합니다.

갱신은 동시 요청에서 한 번만 수행하고, 로그아웃·계정 변경 이후 이전 응답을 반영하지 않습니다. 연결 실패 시 생성 요청을 자동 재전송하지 않습니다. 리다이렉트·임의 인증서 허용·본문 로깅을 사용하지 않습니다. 불확실한 저장 실패는 목록 확인 후 재시도하도록 안내합니다.

앱에는 INTERNET 및 사용자 선택에 따라 요청하는 전경 위치 권한이 있습니다. 백그라운드 위치 권한은 없습니다. 첫 주변 식당 진입에서 명시적으로 동의하기 전에는 위치·지도 요청을 시작하지 않습니다. 저장하는 것은 기기별 동의 버전 하나뿐이며 위치·검색 결과는 저장하지 않습니다. 이미 동의했다면 다음 진입에서 설명을 생략하고 전경에서 한 번 위치를 확인합니다. OS 위치 권한은 별도이며 허용되지 않았다면 검색하지 않습니다. ‘위치 사용 설정’에서 해제하면 진행 요청·사진·지도·결과를 정리하고 다음 검색에서 다시 동의를 받습니다. 동의 후 검색 결과가 있으면 키가 설정된 지도를 카드 위에 표시합니다. 위치·검색 결과는 별도 DB·파일·채팅 기록에 저장하지 않습니다. Maps SDK 자체의 처리는 Google 정책에 따릅니다.

## 검증

2026-10-04의 0.7.1 재검사는 Android 단위 204개와 격리 에뮬레이터 화면 18개(메뉴 비교 10개·위치 동의 8개)가 모두 통과했습니다. debug/e2e 빌드 성공, 정적 검사 오류 0개·기존 경고 13개입니다. 서버 전체 검사도 1,033개 통과·PostgreSQL 환경 의존 6개 건너뜀입니다. 실제 계정·GPS·Google·OpenAI 연동 성공과는 구분하며, 실제 앱 설치·운영 서버 재시작은 하지 않았습니다. 재현 명령과 남은 적용 조건은 [메뉴 비교 검증 기록](../myserver/dining/MENU_COMPARISON.md#검증-범위)에 정리했습니다.

앞선 0.7.0에서는 Android 단위 202개와 주변 식당 화면 전체 묶음 47개가 통과했습니다. 이번 0.7.1 화면 검사는 변경 영역과 위치 동의에 한정되며 이전 전체 묶음의 재실행 결과로 보고하지 않습니다.

실행 로그·스크린샷·기존 단계별 검증 보고서는 로컬 증거이며 Git에서 제외합니다. 아래 `verification/` 링크는 개발 PC에 보존한 자료를 위한 링크입니다. 저장소에서 재현할 수 있는 단위/기기 검사는 소스에 포함합니다. 격리 서버 실행 도구는 로컬 관리 대상으로, 실제 서버나 계정을 자동 검사에 재사용하지 마세요.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.DesignPreviewTest
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.e2e.ConnectedJourneyTest
```

마지막 검사는 격리 18090 서버와 .e2e 앱에서만 동작하고 매번 임의 계정을 생성합니다. 인접 백엔드 verification/morrow-e2e/에 실행 설정이 있습니다. 임시 H2 DB는 서버 종료 시 사라집니다.

자동 목표는 [0.4 검증 보고서](verification/GOAL_SETUP_RESULTS.md), 앞선 화면·채팅·지도 개선은 [0.3 검증 보고서](verification/REFINED_RESULTS.md)를 확인하세요. [연결 검증 보고서](verification/CONNECTED_RESULTS.md)는 0.2, [디자인 문서](DESIGN_DIRECTION.md)와 [이전 검증](verification/RESULTS.md)은 0.1 시점의 기록입니다.

## 주변 식당 · 확인된 메뉴

메뉴 사용 검토 중인 로컬 개발용 응답은 `developmentPreview=true`로 구분하고 각 메뉴에 ‘개발용 · 사용 검토 중’을 표시합니다. 필드가 없는 기존 응답과 승인된 메뉴의 표시는 유지합니다. 분량·영양·영양 출처 미공개 상태는 그대로 보존하며 미확인 숫자를 0으로 만들지 않습니다. 개발용 표시를 release 빌드에서 숨기지 않습니다.

실제 자료를 검증하려면 [백엔드 로컬 메뉴 연결 안내](../myserver/dining/README.md#로컬-개발용-메뉴-연결)의 별도 18090 H2 서버와 `.e2e` 앱을 사용합니다. 기존 debug 앱·로그인·8080 서버·MySQL과 분리합니다. 정확한 식당 ID와 좌표를 명시한 `ReviewedMenuConnectedTest`는 실제 Retrofit 추천 응답을 카드에 표시하고 재생성 후 유지되는지 검사합니다. 필요한 실행 인자가 없으면 건너뛰며 실제 GPS 취득·지도·사진 성공을 뜻하지 않습니다. 검사에 사용하는 좌표는 명시적 시험 입력이고 앱의 사용자 위치 검색은 바꾸지 않습니다.

```sh
./gradlew :app:testE2eUnitTest -PmorrowTestBuildType=e2e
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e \
  -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.ReviewedMenuConnectedTest \
  -Pandroid.testInstrumentationRunnerArguments.verifiedPlaceId=VERIFIED_PLACE_ID \
  -Pandroid.testInstrumentationRunnerArguments.latitude=TEST_LATITUDE \
  -Pandroid.testInstrumentationRunnerArguments.longitude=TEST_LONGITUDE
```

인자는 검수한 실제 지점 자료로 바꿔야 하며 위 문자열은 예시 자리표시자입니다. 이 검사는 별도 임시 계정을 생성해 추천을 한 번 요청하므로 Google Nearby Search 비용이 발생할 수 있습니다. 기존 `.e2e` 저장 세션이 있으면 임의로 지우지 않고 실패합니다. 일반 레이아웃 검사는 합성 자료만 사용하며 이 외부 연결 검사를 자동으로 포함하지 않습니다.

2026-10-03 최종0.6.4 검증: 전체 Android 단위156개·격리 에뮬레이터37개 통과(실패·오류·skip0, 동의8·사진/출처5·ART 사진 계약3·카드7·반경11·메뉴3). debug/e2e/검사 APK 빌드와 lint도 성공했고 lint 오류0·기존 경고13건입니다. 격리 검사는 실제 계정·GPS·HTTP·Google을 사용하지 않으며 실제 앱에는0.6.4-quick-discovery/코드12를 데이터를 지우지 않고 설치했습니다. 실제 검색에서 첫 카드와 다음 카드 사진이 클릭 없이 표시되고, 화살표로 닫은 뒤 재진입하면 동의를 생략하고 검색하는 것을 확인했습니다. 기존 에뮬레이터 지도 네트워크 경고는 별도 문제로 남아 있으며 지도 타일 성공을 뜻하지 않습니다. [최신 검증 보고서](verification/PERSONAL_DINING_RESULTS.md#064-추가-사진-자동-표시아이콘동의-기억)

격리 UI/사진 검사는 별도 서버 없이 다음 명령으로 재현할 수 있습니다. 실제 debug 앱이나 실제 계정으로 실행하지 마세요.

```sh
./gradlew :app:connectedE2eAndroidTest -PmorrowTestBuildType=e2e -Pandroid.testInstrumentationRunnerArguments.class=com.daniel.health.morrow.NearbyConsentTest,com.daniel.health.morrow.remote.PhotoResponseContractTest,com.daniel.health.morrow.RichDiningLayoutTest,com.daniel.health.morrow.NearbySwipeCardsTest,com.daniel.health.morrow.NearbyRadiusSelectorTest,com.daniel.health.morrow.PersonalDiningLayoutTest
```

0.6.2는 기존 반경 선택 목록창을 한 줄 커스텀 바로 바꿉니다. 기본 Android SeekBar를 사용하지 않으며7개 정해진 값 중 선택합니다. 드래그 중에는 값만 미리 표시하고 손을 놓을 때 변경값을 한 번 반영합니다. 취소·세로 스크롤·같은 값 선택·비활성 상태의 조작으로 검색하지 않습니다. 위치 동의 전에는 메모리의 반경만 변경하며 화면 전체를 다시 만들지 않아 선택 바의 포커스를 유지합니다. 동의 후 변경을 확정하면 기존 전경 위치 확인·검색 절차를 사용합니다. 키보드 방향키와 TalkBack으로도 선택할 수 있습니다. 지도와 카드는 계속 한 화면이며 서버/API·DB·Google 설정·기존 MyApplication은 변경하지 않습니다. 이 UI 변경에는 서버 재시작이 필요하지 않습니다.

2026-10-03 최종0.6.2 검증: 전체 Android 단위155개·격리 에뮬레이터 화면25개 통과(실패·오류·skip0, 반경11·카드7·메뉴3·사진4). debug/e2e/검사 APK 빌드와 lint도 성공했고 lint 오류0·기존 경고13건이며 새 경고는 없습니다. 반경의7단계·드래그 확정·취소·세로 스크롤·비활성·키보드/접근성 선택과 기존 카드·메뉴·사진을 합성 데이터로 확인했습니다. [반경 바 화면](verification/dining/25-radius-slider-fixture.png)은 위치 동의 전의 합성 UI이며 실제 식당 추천이 아닙니다. 실제GPS·HTTP/Google/AI 호출·사용자MySQL을 사용하지 않았으며 실제 지도 타일·식당 검색은0.6.2에서 다시 검사하지 않았습니다.

실제 앱에는0.6.2-radius-bar/코드10 APK를 기존 데이터를 지우지 않고 덮어 설치했습니다. 최초 설치일2026-09-28과 기존 fine/coarse 위치 권한 허용을 유지했습니다. 아래0.6.1 결과와 실제 지도 smoke는 이전 버전의 검증 기록입니다.

0.6.1은 식당 결과를 카드 스와이프로 바꾸고 지도와 카드를 한 화면으로 통합했습니다. 검색 반경·서버 추천 순서·평점·출처·메뉴 조건은 그대로이며 API 추가나 서버 재시작은 필요하지 않습니다. 별도의 ‘지도/카드’ 전환 탭 없이 검색 결과가 있으면 설정된 지도 아래에 같은 선택 상태의 카드를 표시합니다. 지도 미설정·로딩 실패 때도 카드 탐색을 유지합니다. 첫 카드와 마지막 카드는 이어서 순환하지 않으며 검색 결과가 갱신되면 첫 카드부터 시작합니다. 회전·백그라운드 복귀 시 메모리의 선택을 유지하지만 프로세스 종료 후 장소를 복원하거나 디스크에 저장하지 않습니다. 당시 사진은 명시적 조회였고0.6.4부터 선택된 카드가 보일 때 자동 표시합니다.

2026-10-03 앞선0.6.1 통합 화면 최종 검증: 전체 단위155개, 격리 에뮬레이터 화면18개 통과(실패·오류·skip0). 당시 debug/e2e/검사 APK 빌드와 lint는 성공했고 lint 오류0·기존 경고13건입니다. 스와이프/버튼·양끝 경계·320dp 화면의 카드 내용 폭·공유 선택·재생성·사진 취소·기존 메뉴와 검색 반경을 합성 데이터로 확인했습니다. 실제 앱에는0.6.1 APK를 기존 데이터를 지우지 않고 덮어 설치했습니다.

별도 명시적 opt-in debug 지도 검사1개도 통과했습니다. 고정 서울 합성 지점으로 실제 Google 타일 로딩, 카드 선택 시 마커 강조, 백그라운드 복귀 시 같은 MapView 유지, 회전 시 새 MapView에서 선택 복원을 확인했습니다. GPS·서버·Places 검색은 사용하지 않았으며 실제 식당 검색200·실제 메뉴 공급·Google 사진 조회를 재검증한 결과는 아닙니다. 이 외부 연결 검사는 일반 격리 검사에 자동 포함되지 않습니다.

새 개인화 식당 API를 적용하려면 Spring 서버를 새 코드로 재시작해야 합니다. 공식 메뉴 데이터는 기본적으로 비어 있으며 자동 수집되지 않습니다. [Google 지도 설정과 DNS 문제 해결](GOOGLE_MAPS_SETUP.md), [0.5 검증 보고서](verification/PERSONAL_DINING_RESULTS.md)를 확인하세요.

0.6.0은 식당별 추천 이유, Google 평점·평가 수와 선택적 사진 표시를 추가했습니다. **새 Spring 코드로 재시작해야 반영되며 DB 변경은 없습니다.** 해당 작업에서 사용자 서버는 임의로 재시작하지 않았습니다. 확인된 메뉴가 있으면 목표 열량과 실제 기록의 탄단지 구성을 참고하고, 없으면 가까운 거리 구간에서 평가 수를 반영한 평점을 비교합니다. Google Nearby Search의 평점·평가 수는 Enterprise 과금 필드이고 사진 조회는 별도 비용이 발생할 수 있습니다. 당시 사진은 자동 요청하지 않았으며0.6.4부터 선택된 카드에서 자동 표시합니다. 공식 메뉴 원본이 없는 현재 환경에서는 실제 메뉴 추천이 채워지지 않습니다.

0.5.1은 현재 위치 확인에서 한 provider의 실패로 전체 요청이 끝나는 문제를 보완합니다. 활성 fused/network/GPS를 같은 제한 시간 안에서 확인하고 첫 유효한 위치로만 검색합니다. 에뮬레이터의 테스트 위치는 [위치 설정 안내](GOOGLE_MAPS_SETUP.md)에서 변경할 수 있습니다. 앱 코드에 고정 위치를 사용하지 않습니다.

앞선0.5.2는 화면 상단의 ‘검색 반경’ 버튼과 커스텀 선택창을 추가했으며0.6.2에서 목록창을 한 줄 바로 교체합니다. 위치 동의 전에는 반경만 선택하며 위치·서버 요청을 보내지 않습니다. 동의 후 다른 반경을 선택하면 현재 위치를 다시 확인해 검색합니다. 검색 중에는 반경을 바꿀 수 없으며, 기존 API로 전환하는 경우에도 같은 반경을 사용합니다. 회전 시 선택값을 유지하지만 화면을 완전히 닫거나 앱 프로세스가 종료되면 기본값으로 돌아갑니다. 위치나 검색 결과를 별도로 저장하지 않습니다. 서버는 이미100~5,000m를 지원하므로 이 변경을 위해 재시작할 필요가 없습니다.

## 자동 목표 설정

나이·성별·키·현재 체중·목표 체중·활동량을 사용합니다. 계산 결과 화면을 보는 것만으로 프로필이나 체중을 저장하지 않습니다. ‘이 목표로 시작하기’를 누르면 서버가 같은 입력으로 다시 계산해 목표 칼로리와 최초 체중을 저장합니다. 탄단지는 그 칼로리의 50%·20%·30%를 배분한 계획용 표시값입니다.

예상 기간은 두 단순 계산 가정을 비교한 계획용 범위이며 도달 보장이나 의학적 예측 구간이 아닙니다. 유지 목표는 기간을 표시하지 않고, 장기 계산이 어려우면 기록 후 재확인하도록 안내합니다. 미성년자·임신/수유·별도 식사 관리가 필요한 경우 등 자동 계산 대상 밖이면 숫자를 만들어 넣지 않습니다. 명시적으로 선택한 경우에만 전문가와 정한 칼로리를 직접 입력할 수 있습니다. 기존 회원의 건강정보 수정은 기존 수동 목표와 선택적 체중 기록 동작을 유지합니다.

[계산 기준·안전 범위·API 계약](../myserver/verification/morrow-e2e/GOAL_SETUP_CONTRACT.md)

## 남은 범위

사진 음식 인식 UI, 기간별 상세 영양소 차트, 문자 단위 스트리밍 응답, 알림·다크 모드·태블릿 최적화는 아직 이전하지 않았습니다. 식사 편집의 섭취량별 가로 게이지와 기간 통계 차트는 별도 기능입니다. 코치는 REST 응답과 상태 조회를 사용합니다. 모델 제공자가 비활성화되거나 실패하면 실제 오류를 표시합니다. 유료 AI 답변 품질과 실제 MySQL의 전체 사용자 시나리오는 격리 H2 검증과 구분해야 합니다. 스토어 배포 준비 완료를 의미하지 않습니다.

## 구조

WelcomeActivity·AuthActivity·ProfileActivity는 첫 진입과 계정, LiveActivity·LiveState는 실제 화면, RecordActivity·RecordPayloads는 편집과 검증, NearbyRestaurantsActivity는 전경 위치·지도·식당, remote/HealthGateway는 서버 계약·세션 격리, ui/DesignUi는 공통 스타일을 담당합니다. MainActivity·DemoJournal은 내부 디자인 검증 전용입니다.
