# 4.9 Daily Mission 최소 변경 설계

## 기존 구조 확인

- 건강 데이터: `AiHealthContextService`가 현재 7일과 이전 7일의 체중·음식·운동 기록을 각각 한 번씩 조회하고 `HealthSummary`와 기록 여부를 계산한다. 기존 AI 피드백용 전체 JSON은 개인정보와 과도한 수치가 있으므로 미션 모델 입력으로 재사용하지 않는다.
- 시간: 서버 `Clock`은 `Asia/Seoul`이다. 회원과 오늘 날짜 조합이 미션 식별자다.
- 보상: `RewardEvent`에 `(member_id, reward_type, reward_date)` 유일 제약이 있다. `GamificationService.onRecordCreated`는 Health Streak와 업적도 변경하므로 미션 완료에서 호출하지 않는다. 별도의 미션 보상 메서드가 `MemberProgress` XP만 변경한다.
- 인증: `/api/members/{memberId}/**`는 JWT와 회원 소유권 인터셉터가 보호한다. 미션 자체의 회원 소유권도 완료 서비스에서 재확인한다.
- Android: Home의 Coach Hero 아래에 독립 미션 카드가 들어갈 공간이 있고 기존 Home·Gamification·Coach ViewModel이 분리돼 있다.

## 데이터와 요청 흐름

1. Home의 독립 미션 ViewModel이 `POST /api/members/{memberId}/daily-missions/today`로 오늘 미션을 확보한다. 일반 Home 데이터 실패/지연과 상태를 공유하지 않는다.
2. 서버는 짧은 트랜잭션에서 회원 행을 잠그고 `(member, missionDate)`의 기존 미션을 확인한 뒤 처음 한 번만 `PENDING`을 저장한다. 유일 제약은 최후의 동시성 방어다.
3. 서버는 트랜잭션 밖에서 제한된 사실 레지스트리를 구성한다. 기록이 의미 있게 부족하면 AI를 호출하지 않고 안전한 `RECORD` 미션을 선택한다. 그렇지 않으면 전용 AI 생성기가 구조화 JSON을 최대 1회(+검증 실패 시 제한적 재생성 1회) 요청한다. 채팅·RAG·지식·임베딩 경로는 사용하지 않는다.
4. 서버는 후보의 길이, 카테고리, 참조 Fact ID, 수치·의학·극단적 표현, 실제 앱 기록과의 일치 여부, 최근 미션 반복을 검사한다. 실패하면 결정적 fallback을 쓴다.
5. 별도 짧은 트랜잭션이 `READY/ACTIVE`로 확정한다. 동시 요청은 기존 행을 읽으며 새 AI 요청을 만들지 않는다. `PENDING`은 제한된 대기/재조회로 처리하고 오래 멈춘 claim은 lease와 소유 토큰으로 안전하게 복구한다.
6. 사용자가 오늘의 `ACTIVE` 미션을 직접 완료하면 한 트랜잭션에서 `COMPLETED`와 `DAILY_MISSION +10 XP`를 반영한다. 중복 완료는 기존 결과만 반환한다. 완료만으로 Health Streak/lastActiveDate를 변경하지 않는다.
7. Android는 서버 응답을 authoritative로 표시하고 완료 후 진행도와 Coach 반응을 갱신한다. `LEVEL_UP`/`ACHIEVEMENT` 표시가 미션 축하보다 우선한다.

## API 계약

- `GET /api/members/{memberId}/daily-missions/today`: 기존 오늘 미션 조회, 생성하지 않음.
- `POST /api/members/{memberId}/daily-missions/today`: 없으면 lazy 생성, 있으면 동일 미션 반환. 진행 중에는 `PENDING` 응답 허용.
- `POST /api/members/{memberId}/daily-missions/{missionId}/complete`: 오늘의 본인 `ACTIVE` 미션만 완료.
- 응답: `id`, `missionDate`, `category`, `title`, `description`, `reason`, `status`, `rewardXp`, `generationSource`, `completedAt`. 내부 `usedFactIds`/원본 건강 데이터/프롬프트는 API에 포함하지 않는다.

## 구현·검증 경계

- 백엔드는 전용 Entity/Repository, 사실 매퍼, 생성기/검증기, claim/finalize·완료 서비스, 컨트롤러 및 테스트에 변경을 한정한다. 현재 `ddl-auto=update` 설정을 유지하며 기존 테이블을 지우지 않는다.
- Android는 미션 API/Repository/독립 ViewModel·상태, Home 카드, 완료 이벤트 연결 및 테스트에 변경을 한정한다.
- 검증은 단위·통합·기기 테스트와 실제 Android–Spring–MySQL–OpenAI 시나리오를 구분해 보고한다. 실제 호출·행·보상·지연 증거가 없는 항목은 통과로 표기하지 않는다.
