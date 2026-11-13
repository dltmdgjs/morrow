<div align="center">

<h1>morrow</h1>

<p><strong>내 기록을 바탕으로 식사와 운동을 고르는 건강관리 앱</strong></p>

<p>식사 · 운동 · 체중 기록부터 통계, AI 코칭, 주변 식당 추천까지</p>

<p>
  <a href="#1-소개">1. 소개</a> ·
  <a href="#2-주요-기능">2. 주요 기능</a> ·
  <a href="#3-실행">3. 실행</a> ·
  <a href="#4-사용-기술">4. 사용 기술</a> ·
  <a href="#5-reference">5. Reference</a> ·
  <a href="#6-license">6. License</a>
</p>

</div>

<br>

## 1. 소개

식사와 운동을 기록해도, 다음에 무엇을 먹고 어떤 운동을 할지 정하는 일은 따로 남습니다. 먹은 양과 운동 시간을 쌓아두는 데서 그치지 않고, 기록이 실제 선택에 도움이 되는 서비스를 만들고자 했습니다.

**morrow**는 식사·운동·체중을 한곳에 기록하고, 내 목표와 최근 기록을 참고해 다음 식사와 운동을 제안하는 Android 건강관리 앱입니다.

## 2. 주요 기능

| 기능 | 할 수 있는 일 |
| :--- | :--- |
| **목표 설정** | 신체 정보와 활동량을 입력하면 하루 목표 열량·영양소와 예상 기간을 확인할 수 있습니다. |
| **식사·운동·체중 기록** | 검색·사진·직접 입력으로 식사를 남깁니다. 운동 시간에 따른 예상 소모 열량을 확인하고, 체중은 눈금을 드래그해 기록합니다. |
| **기록 통계** | 날짜별 기록을 살펴보고, 최근 7일·30일의 체중 변화와 섭취·운동 소모 열량을 그래프로 비교합니다. |
| **AI 코치** | 대화를 이어가며 식단과 운동을 추천받고, 오늘·주간·월간 기록을 분석합니다. 영양소와 기록 요약은 게이지·그래프로 확인할 수 있습니다. |
| **미션과 운동 계획** | 오늘의 미션을 확인하고 추천 운동을 체크리스트로 만듭니다. 완료로 표시한 운동은 기록에도 저장됩니다. 참고 영상은 앱 안에서 재생합니다. |
| **주변 식당 추천** | 원하는 반경 안의 식당을 지도와 카드로 살펴봅니다. 확인된 공식 메뉴는 좌우로 한 장씩 넘기며, 목표·식사·운동 기록과 비교한 추천 이유도 볼 수 있습니다. |
| **커뮤니티** | 식사와 운동 기록을 공유하고 댓글·응원으로 소통합니다. 운동을 내 계획에 담거나, 사용자명 대신 익명으로 글과 댓글을 남길 수 있습니다. |

## 3. 실행

### 앱 둘러보기

<div align="center">

https://github.com/user-attachments/assets/a3889a68-1541-4cf5-bfb8-908304befe56

<sub>가상 기록으로 홈, 기록 입력, 통계, 커뮤니티와 코치를 둘러봅니다.</sub>

</div>

### 코치 기능별 시연

<sub>가상 기록으로 받은 실제 서버·AI 응답을 촬영용 앱에서 재생했습니다. 기존 회원의 기록은 사용하지 않았습니다.</sub>

<details>
<summary><strong>운동 추천과 계획</strong></summary>

<div align="center">

https://github.com/user-attachments/assets/6a9ad6bc-0c6a-41b1-a337-9b2005fa6d9c

<sub>추천 운동을 계획에 담고, 마친 운동을 체크해 자동으로 기록합니다.</sub>

</div>

</details>

<details>
<summary><strong>식단 추천</strong></summary>

<div align="center">

https://github.com/user-attachments/assets/f63d60ec-52f6-427e-8d6e-c0eb095c027d

<sub>추천 메뉴의 영양소를 비교하고, 기록 팝업으로 이어집니다.</sub>

</div>

</details>

<details>
<summary><strong>오늘·주간·월간 기록 분석</strong></summary>

<div align="center">

https://github.com/user-attachments/assets/8992789f-d6b5-4cf9-b42c-4a76f936f874

<sub>분석 기간을 선택하고, 기록 요약·그래프·상세 수치를 확인합니다.</sub>

</div>

</details>

<details>
<summary><strong>주변 식당·메뉴 추천</strong></summary>

<div align="center">

https://github.com/user-attachments/assets/55701596-06b5-46b5-9a10-3ab46d2d0708

<sub>메뉴를 화살표·스와이프로 하나씩 넘기고 공식 영양 정보와 추천 이유·상세 설명을 확인합니다. 지도 화면은 포함하지 않습니다.</sub>

</div>

</details>

<details>
<summary><strong>오늘의 미션 완료</strong></summary>

<div align="center">

https://github.com/user-attachments/assets/28e5414b-e3da-4a2d-ba13-e176df6d3638

<sub>완료 확인 팝업을 거쳐 체크 상태와 진행도가 바뀌는 모습입니다.</sub>

</div>

</details>

### 화면 미리보기

<table>
  <tr>
    <td align="center" width="33%">
      <strong>홈</strong><br><br>
      <a href="docs/assets/readme/home.png"><img src="docs/assets/readme/home.png" width="240" alt="날짜별 섭취 열량과 영양소 목표를 보여주는 홈 화면"></a><br>
      <sub>선택한 날짜의 기록과 목표 대비 섭취량</sub>
    </td>
    <td align="center" width="33%">
      <strong>식사 기록</strong><br><br>
      <a href="docs/assets/readme/record.png"><img src="docs/assets/readme/record.png" width="240" alt="홈 위에 열린 식사 기록 수정 팝업과 영양소 게이지"></a><br>
      <sub>섭취량에 따른 영양소·목표 대비 게이지</sub>
    </td>
    <td align="center" width="33%">
      <strong>통계</strong><br><br>
      <a href="docs/assets/readme/statistics.png"><img src="docs/assets/readme/statistics.png" width="240" alt="체중 변화 그래프와 주간 섭취 및 운동 소모 열량 합계"></a><br>
      <sub>체중 변화와 주간 섭취·소모 합계</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <strong>코치</strong><br><br>
      <a href="docs/assets/readme/coach.png"><img src="docs/assets/readme/coach.png" width="240" alt="AI 코치의 추천 버튼과 오늘의 미션 화면"></a><br>
      <sub>기록 분석, 식단·운동 추천과 오늘의 미션</sub>
    </td>
    <td align="center">
      <strong>커뮤니티</strong><br><br>
      <a href="docs/assets/readme/community.png"><img src="docs/assets/readme/community.png" width="240" alt="운동 기록을 공유한 커뮤니티 피드 화면"></a><br>
      <sub>식사·운동 기록 공유와 댓글·응원</sub>
    </td>
    <td align="center">
      <strong>체중 기록</strong><br><br>
      <a href="docs/assets/readme/weight.png"><img src="docs/assets/readme/weight.png" width="240" alt="눈금을 드래그해 몸무게를 입력하는 체중 기록 화면"></a><br>
      <sub>눈금을 움직여 간편하게 입력하는 몸무게</sub>
    </td>
  </tr>
</table>

<sub>음식·운동 수치는 제공된 자료를 사용했습니다. 계정·날짜·섭취량·운동 시간·체중은 시연용이며, 실제 회원의 건강 기록은 포함하지 않습니다.</sub>

빌드·서버 설정은 [개발 안내](docs/DEVELOPMENT.md#실행-방법), 앱 빌드와 테스트는 [Android 문서](MorrowAndroid/README.md)를 참고해 주세요.

## 4. 사용 기술

| 분야 | 사용 기술 |
| :--- | :--- |
| **백엔드** | Java 17 · Spring Boot · Spring Data JPA · Spring Security · JWT |
| **프론트엔드** | Android · Java · Android Views · Retrofit · OkHttp · Gson · Media3 |
| **데이터베이스** | MySQL |
| **AI** | Spring AI · OpenAI |
| **지도·로그인** | Google Maps SDK · Google Places API · Credential Manager · Google 로그인 |
| **개발·테스트** | Gradle · JUnit · Mockito · H2 · AndroidX Test · Espresso |

## 5. Reference

| 사용한 자료·서비스 | 활용 |
| :--- | :--- |
| [식품의약품안전처 식품영양성분 DB](https://various.foodsafetykorea.go.kr/nutrient/general/down/historyList.do) | 내려받은 자료를 서비스에 맞게 가공해 음식 검색과 영양소 계산에 사용했습니다. |
| [Compendium of Physical Activities](https://pacompendium.com/) | 운동 강도(MET)를 참고해 서비스용 운동 자료를 새로 구성했습니다. 체중과 운동 시간을 반영해 예상 소모 열량을 계산합니다. |
| [국민체력100 동영상 정보](https://www.data.go.kr/data/15108846/openapi.do) | 서울올림픽기념국민체육진흥공단이 제공하는 운동 안내 영상과 관련 정보 |
| [Google Maps SDK for Android](https://developers.google.com/maps/documentation/android-sdk/overview) | 앱 안의 지도 표시 |
| [Google Places API](https://developers.google.com/maps/documentation/places/web-service/overview) | 주변 식당 검색과 장소·평점·사진 정보 |
| [샐러디](https://www.salady.com/menu/content2) · [맥도날드](https://www.mcdonalds.co.kr/gmal/kor/menu/information/nutrition) · [맘스터치](https://www.momstouch.co.kr/brand/notice-view.php?idx=49) · [써브웨이](https://www.subway.co.kr/menuList/sandwich) 등 [브랜드별 공식 자료](myserver/dining/ALL_FRANCHISE_MENU_COVERAGE.md#현재-공식-자료-대조) | 공식 메뉴명과 공개된 영양정보를 확인해 메뉴 비교에 사용 |

<sub>브랜드 공통 메뉴는 지점에 따라 다를 수 있습니다. 외부 자료의 이용 조건은 각 제공처의 안내를 따릅니다.</sub>

## 6. License

[MIT License](LICENSE)
