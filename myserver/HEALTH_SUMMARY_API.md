# HealthSummary 설계 및 API 명세

## 책임 분리

- 기존 `StatisticsResponse`: 차트용 날짜별 체중·섭취·운동 시계열
- 신규 `HealthSummaryResponse`: 원본 기간 기록에서 요청 시 계산하는 객관적 분석값
- HealthSummary는 Entity나 DB 테이블이 아니며 저장하지 않는다.

## API

```http
GET /api/members/{memberId}/health-summary?startDate=yyyy-MM-dd&endDate=yyyy-MM-dd
```

- 범위는 시작일과 종료일을 모두 포함한다.
- 회원 없음: `404 Not Found`
- 잘못된 기간(`startDate > endDate`): `400 Bad Request`
- 기록 없음: `200 OK`; 측정값 부재는 `null`, 객관적인 횟수·일수·기록률은 `0`/`0.0`

## 계산 정책

1. 주간/월간 Android 선택은 기존 동작을 유지해 최근 7일/최근 30일이다.
2. `averageCaloriesPerPeriodDay = 기간 총 섭취 칼로리 / totalDays`이다.
3. `averageCaloriesPerRecordedDay = 기간 총 섭취 칼로리 / foodRecordedDays`이다.
4. 탄수화물·단백질·지방 평균은 식단 기록일을 분모로 한다.
5. 식단 기록이 없으면 모든 영양 평균과 목표 대비 차이는 `null`이다.
6. `averageCalorieDifferenceFromGoalPerRecordedDay = averageCaloriesPerRecordedDay - dailyCalorieGoal`이다.
7. 체중 변화는 기간 내 마지막 실제 체중에서 첫 실제 체중을 뺀다. 결측 날짜를 채우지 않는다.
8. 체중 기록 0건은 start/latest/change가 모두 `null`, 1건은 start/latest만 실제값이고 change는 `null`이다. 둘 다 `INSUFFICIENT_DATA`다.
9. 체중 기록이 2건 이상일 때 `abs(change) < 0.20kg`이면 `STABLE`; 그 외 양수는 `UP`, 음수는 `DOWN`이다.
10. `differenceFromGoal = latestWeight - goalWeight`이다. 양수는 현재가 목표보다 높고 음수는 낮다는 뜻이며 건강 판정이 아니다.
11. 프로필 미완료 회원의 DB 임시 목표값은 노출하지 않고 목표 체중·목표 칼로리·관련 차이를 `null`로 반환한다.
12. 운동 일수는 distinct 날짜, 총 운동 횟수는 모든 ExerciseRecord 행 수다. 운동 기록이 없으면 평균 운동시간만 `null`이고 합계/횟수는 0이다.
13. 식단·체중 기록률은 `recordedDays / totalDays * 100`, `HALF_UP` 소수점 1자리다. 운동은 매일 수행 의무로 오해하지 않도록 completion rate를 제공하지 않는다.
14. 평균 칼로리·영양소·운동시간과 기록률은 `BigDecimal`, `HALF_UP`, 소수점 1자리다. 체중 원본과 변화는 DB 정밀도를 유지한다.

## Response

```json
{
  "period": {
    "startDate": "2026-08-02",
    "endDate": "2026-08-08",
    "totalDays": 7
  },
  "weight": {
    "startWeight": 69.00,
    "latestWeight": 68.30,
    "change": -0.70,
    "goalWeight": 65.00,
    "differenceFromGoal": 3.30,
    "trend": "DOWN"
  },
  "nutrition": {
    "averageCaloriesPerPeriodDay": 137.1,
    "averageCaloriesPerRecordedDay": 960.0,
    "dailyCalorieGoal": 2000,
    "averageCalorieDifferenceFromGoalPerRecordedDay": -1040.0,
    "averageCarbohydratePerRecordedDay": 130.0,
    "averageProteinPerRecordedDay": 52.0,
    "averageFatPerRecordedDay": 22.0
  },
  "exercise": {
    "exerciseDays": 1,
    "totalExerciseCount": 1,
    "totalMinutes": 45,
    "averageMinutesPerExerciseDay": 45.0,
    "totalCaloriesBurned": 220
  },
  "record": {
    "foodRecordedDays": 1,
    "weightRecordedDays": 2,
    "exerciseRecordedDays": 1,
    "foodRecordCompletionRate": 14.3,
    "weightRecordCompletionRate": 28.6
  }
}
```

위 숫자는 2026-08-02~08의 현재 E2E 데이터에 대한 예상값이며 특정 memberId를 생산 코드에 고정하지 않는다.

## Android 연동

- 기존 Statistics는 날짜별 시계열을 계속 담당하고 HealthSummary는 별도 Retrofit 요청으로 조회한다.
- `LAST_7_DAYS`와 `LAST_30_DAYS`가 계산한 하나의 시작일/종료일을 두 API가 함께 사용한다.
- 두 요청의 data/loading/error 상태를 독립 관리한다. 한 요청이 실패해도 다른 요청의 성공 데이터는 유지한다.
- 체중·영양 평균의 nullable 값은 Android에서도 wrapper 타입으로 보존하여 실제 0과 기록 없음을 구분한다.
- 기간을 빠르게 전환했을 때 이전 callback이 최신 화면을 덮지 않도록 요청 generation을 검증한다.
- 화면 회전 시 ViewModel의 현재 기간을 토글에 다시 반영한다.

## 검증 결과 (2026-08-08)

- 실제 MySQL `health_manager`의 체중 69.00/68.30kg, 음식 360/600kcal, 운동 45분/220kcal를 JDBC로 직접 확인했다.
- 같은 데이터에 대한 curl 응답이 위 예시 JSON과 일치했고 기존 `/statistics`도 함께 `200 OK`를 유지했다.
- HealthSummary 한 요청은 회원·체중·음식·운동 기간 조회 각 1회, 총 4회의 고정 쿼리를 사용했다.
- Spring 테스트 38개(HealthSummary 신규 26개 포함), Android JVM 테스트 17개가 모두 성공했다.
- Android `assembleDebug`와 `lintDebug`가 성공했다.
- Emulator에서 주간/최근 30일 응답, 실제 Summary 표시, 회전 후 월간 선택 유지, 기존 Home/Record/Settings 데이터 표시를 확인했다.
