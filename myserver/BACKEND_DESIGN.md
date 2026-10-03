# 건강관리 백엔드 설계

## 1. 요구사항과 핵심 결정

- `Member`는 계정과 목표 설정을, `WeightRecord`, `FoodRecord`, `ExerciseRecord`는 날짜별 이력을 담당한다.
- 현재 체중은 `Member.currentWeight`로 중복 저장하지 않고 `WeightRecord`의 최신 값을 조회한다. 쓰기 때 두 값을 동기화할 필요가 없어 정확성이 높다. 조회 비용이 문제가 되는 시점에는 인덱스/캐시 또는 명시적인 비정규화를 검토한다.
- 건강 설정의 크기가 작고 회원과 생명주기가 같으므로 별도 `HealthProfile` 엔티티로 쪼개지 않는다.
- 부모에서 자식 컬렉션을 갖지 않고 기록에서 회원을 바라보는 단방향 `LAZY ManyToOne`을 사용한다. JSON은 DTO로 반환하므로 순환 참조도 없다.
- 체중 POST는 `(member_id, record_date)`가 이미 있으면 해당 행을 갱신한다. DB에도 유니크 제약을 두어 동시 요청에서도 중복 행을 막는다.

## 2. ERD

```text
Member (1) ─────< (N) WeightRecord
  id PK                 id PK
  email UK              member_id FK ─┘
  password              record_date ┐ UK(member_id, record_date)
  name                  weight       ┘
  gender
  age          ─────< FoodRecord (N)
  height                 id PK, member_id FK, record_date, meal_type,
  goal_weight            food_name, amount, calories, carbohydrate, protein, fat
  daily_calorie_goal
  activity_level ─────< ExerciseRecord (N)
                         id PK, member_id FK, record_date, exercise_name,
                         duration, calories_burned
```

## 3. REST API

| 기능 | Method / URL |
|---|---|
| 회원 생성/조회/수정 | `POST /api/members`, `GET/PUT /api/members/{memberId}` |
| 체중 날짜/기간 조회 | `GET /api/members/{memberId}/weights?date=...` 또는 `?startDate=...&endDate=...` |
| 기준일 이전 최신 체중 | `GET /api/members/{memberId}/weights/latest?beforeDate=...` |
| 체중 저장(upsert)/수정 | `POST /api/members/{memberId}/weights`, `PUT .../weights/{weightId}` |
| 식단 날짜/기간/끼니 조회 | `GET .../foods?date=...&mealType=LUNCH` 또는 `?startDate=...&endDate=...` |
| 식단 생성/수정/삭제 | `POST .../foods`, `PUT/DELETE .../foods/{foodId}` |
| 운동 날짜/기간 조회 | `GET .../exercises?date=...` 또는 `?startDate=...&endDate=...` |
| 운동 생성/수정/삭제 | `POST .../exercises`, `PUT/DELETE .../exercises/{exerciseId}` |
| 일일 통합 조회 | `GET .../daily-records?date=...` |
| 기간 통계 | `GET .../statistics?startDate=...&endDate=...` |

날짜 또는 시작/종료일 중 하나의 조회 형태만 허용한다. 일일 통합 API는 화면 진입 시 일관된 스냅샷을 한 번에 받고 모바일 왕복 횟수를 줄이는 장점이 있어 `RecordFragment`에 적합하다. 개별 API는 편집 직후 부분 갱신 등에 사용한다.

## 4. DTO와 Android 대응

- 요청 DTO는 `@Valid`로 날짜, 양수/0 이상, 필수 문자열을 검증하고 엔티티가 HTTP 계약에 노출되지 않게 한다.
- 응답 DTO는 Android 모델과 같은 ISO `LocalDate`, 문자열 enum(`BREAKFAST` 등), 숫자 필드를 사용한다.
- `DailyRecordResponse`는 Android `RecordFragment`의 체중 카드, 영양 요약, 운동 요약, 식단/운동 목록에 바로 대응한다. 기록이 없는 날은 `weight: null`, 빈 배열, 0 합계를 반환한다.
- `StatisticsResponse`는 차트용 날짜별 체중/섭취/소모 배열과 기간 중 **기록된 날짜별 합계의 평균** 영양소를 반환한다. 데이터가 없으면 평균은 0이다.
- 비밀번호는 요청에만 존재하고 응답에는 절대 포함하지 않는다. 현재 보안 범위 밖이므로 평문 저장이지만, Security 도입 시 `PasswordEncoder`로 교체해야 한다.

## 5. 패키지와 데이터 흐름

```text
com.example.myserver
├── domain/{member,weight,food,exercise}  # Entity, enum
├── repository                           # Spring Data JPA
├── dto/{member,weight,food,exercise,record,statistics}
├── service                              # 트랜잭션과 비즈니스 규칙
├── controller                           # HTTP/검증/상태 코드
└── exception                            # 공통 JSON 오류 처리
```

요청은 `Controller → Service(@Transactional) → Repository → JPA → MySQL` 순으로 흐른다. Controller는 HTTP 변환만 담당하고, 회원 소유권 확인·합계·upsert 같은 규칙은 Service가 담당한다. 조회 메서드는 `readOnly=true`, 변경 메서드는 일반 트랜잭션으로 묶는다.
