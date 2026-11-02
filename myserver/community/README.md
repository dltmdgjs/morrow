# 커뮤니티 v1

기존 회원·식사·운동·체중·채팅 테이블을 변경하지 않는 별도 모듈입니다. 글을 읽거나 응원·저장·차단하는 동작은 건강 기록을 만들지 않습니다. AI·Google API도 호출하지 않습니다.

## 구조와 데이터 경계

`인증 필터 → 회원 본인 확인 → CommunityController → CommunityService → community 전용 JPA Repository → 새 테이블`

- 모든 경로는 `/api/members/{memberId}/community` 아래에 있으며 기존 인증과 본인 경로 검사를 사용합니다.
- 공개 작성자는 `CommunityProfile.id`와 닉네임만 사용합니다. 건강 프로필의 이름·이메일·회원 ID·나이·성별·체중·GPS는 공개 DTO에 없습니다.
- 닉네임을 아직 설정하지 않은 작성자는 무작위 공개 닉네임을 받습니다. 조회만으로 프로필을 생성하지 않습니다.
- 공유자는 자기 식사/운동 기록 하나를 선택합니다. 이름은 연결되지만 영양정보·분량, 운동 시간은 각각 명시적으로 선택해야 포함됩니다. 미선택 값은 `null`이며 0으로 바꾸지 않습니다.
- 공개 기록은 당시의 별도 사본입니다. 비공개 원본의 수정·삭제가 게시글이나 다른 사람의 저장 계획을 변경하지 않습니다. 글 수정은 본문만 바꾸며 공개 항목을 바꾸려면 삭제 후 다시 작성합니다.
- 사진은 5MiB 이하 JPEG/PNG만 실제 디코딩합니다. 원본 각 변 4096px 이하, 저장 사진 최대 변 1600px·3MiB 이하 JPEG로 다시 인코딩하여 원본 EXIF/GPS/파일명을 보관하지 않습니다. 동시 디코더는 두 개입니다.
- 사진은 별도 테이블의 큰 바이너리 값으로 저장합니다. 글 목록은 사진을 로드하지 않습니다. 사진 요청도 글의 삭제·숨김·양방향 차단을 검사하며 `no-store`를 사용합니다.

## 테이블

| 새 테이블 | 용도 |
|---|---|
| `community_profiles` | 공개 닉네임과 별도 작성자 ID |
| `community_posts` | 글·분류·공개 기록 사본·삭제/숨김 상태·요청 재실행 정보 |
| `community_images` | 메타데이터가 제거된 JPEG (`LONGVARBINARY`/`LONGBLOB`) |
| `community_relations` | 응원·북마크·차단, 행위자/종류/대상 조합 유일 |
| `community_comments` | 댓글·삭제/숨김 상태·요청 재실행 정보 |
| `community_reports` | 신고·운영 조치·처리자와 처리 시각 |
| `community_workout_plans` | 사용자가 담은 운동 계획과 완료 기록 연결 |
| `community_imports` | 식사/계획 가져오기 재실행 방지용 영수증 |

가져온 계획과 기록 ID는 삭제 후 재실행으로 되살아나지 않게 보존합니다. 게시글/댓글 삭제는 논리 삭제이며 공개 조회와 사진 접근에서 제외됩니다. 커뮤니티 자료의 보관·물리 삭제 정책은 운영 정책에 맞춰 별도로 관리해야 합니다.

## API/DTO 요약

공통 접두사는 `/api/members/{memberId}/community`입니다. 작성·반응 응답은 공개 DTO이며 기존 건강 엔티티를 직접 직렬화하지 않습니다.

| 경로 | 동작 |
|---|---|
| `GET me`, `PUT profile` | 공개 닉네임과 본인의 운영 권한 확인/변경 |
| `GET posts` | `category=ALL/MEAL/EXERCISE/QUESTION`, `view=ALL/SAVED/MINE`, `beforeId`, `size` |
| `POST posts` | JSON 또는 multipart `data`(JSON) + 선택적 `image`; 직접 선택한 자기 기록을 사본으로 첨부 |
| `GET/PATCH/DELETE posts/{postId}` | 글 조회/자기 본문 수정/삭제 |
| `GET posts/{postId}/image` | 인증·공개 범위 검사 후 JPEG 반환 |
| `PUT posts/{postId}/cheer`, `bookmark` | `{active:true/false}`로 멱등적 반응 설정 |
| `GET/POST posts/{postId}/comments` | 최신 ID 먼저 페이지 조회/댓글 작성 |
| `PATCH/DELETE comments/{commentId}` | 자기 댓글 수정/삭제 |
| `POST reports` | 글 또는 댓글 신고, 이유 `SPAM/HARASSMENT/MISINFORMATION/OTHER` |
| `GET blocks`, `PUT blocks/{authorId}` | 차단 목록/`{blocked:true/false}` 설정 |
| `POST posts/{postId}/meal` | 사용자가 확인한 음식 기준 ID·양·끼니·날짜로 내 식사 기록 생성 |
| `POST posts/{postId}/plan` | 사용자가 확인한 운동 기준 ID·시간으로 오늘 계획만 생성 |
| `GET plans?date=...`, `POST plans/{planId}/complete` | 내 계획 조회/확인한 완료 체크로 운동 기록을 한 번 생성 |
| `GET reports`, `POST reports/{reportId}/resolve` | 허용된 운영자만 신고 조회/처리 |

목록 응답은 `posts/comments/reports`, `hasMore`, `nextBeforeId`입니다. ID 내림차순 DB 페이지 조회에 삭제·숨김·양방향 차단 필터를 함께 적용합니다. `size`는 1~50, 기본 20입니다.

식사 가져오기는 **명시적으로 선택한** 음식 기준 데이터로 기존 `FoodRecordService.createFromMaster`를 호출합니다. 공유자의 영양값을 복사하거나 이름으로 자동 매칭하지 않습니다. 운동 계획 역시 활성화된 분 단위 운동 기준을 사용자가 선택해야 하며, 작성자의 소모 칼로리는 복사하지 않습니다.

계획 완료 시 기존 `ExerciseRecordService.createFromMaster`가 수신자의 체중과 MET 정책으로 계산합니다. 응답은 `{date,plans,recordFeedback}`이며 두 번째 완료 요청의 보상/축하 정보는 `null`입니다. 식사 응답은 기존 `FoodRecordResponse`입니다.

## 재실행·권한·운영

- 글·댓글·가져오기는 소문자 표준 UUID `clientRequestId`를 사용합니다. 같은 키와 내용은 기존 결과를 돌려주고 다른 내용은 409로 거절합니다.
- 회원 행 잠금이 모든 쓰기의 첫 DB 조회입니다. 공개 글/댓글 잠금으로 반응·수정·운영 숨김을 직렬화하며, 계획 완료·건강 기록·보상은 하나의 트랜잭션입니다.
- 일일 제한은 글 30개·댓글 100개·신고 20개입니다. 삭제해도 제한 횟수는 줄지 않습니다.
- 차단은 양방향으로 글·댓글·사진·새 반응·새 가져오기를 제한합니다. 이미 본인에게 저장된 계획·건강 기록은 삭제하지 않습니다.
- `app.community.moderator-member-ids`는 기본 공백입니다. 운영 계정을 명시하지 않으면 누구도 운영 권한을 얻지 않습니다. 실제 회원 ID는 클라이언트에 보내지 않습니다.
- 처리 동작은 `DISMISS`, `HIDE_POST`, `HIDE_COMMENT`입니다. 처리자·시각을 저장하고, 다른 조치로 이미 처리한 신고를 재처리하면 409를 반환합니다.
- 인증 없음 401, 타 회원 경로 403, 볼 수 없는 글/사진/댓글 404, 입력 오류 400, 재실행 충돌 409, 작성/사진 처리 제한 429입니다.

## 적용/복구 체크리스트

1. 실행 중 서버·DB·계정 데이터의 대상과 백업을 먼저 확인합니다. 실사용자의 건강 기록으로 테스트하지 않습니다.
2. 기존 테이블 구조를 복사한 별도 MySQL 검증 DB에서 `community-v1.sql`을 적용하고 최종 실행 파일을 `ddl-auto=validate`로 시작해 실제 타입까지 확인합니다. H2 검사만으로 MySQL 검증을 대체하지 않습니다.
3. 여덟 테이블 이름이 기존 자료와 충돌하지 않는지 확인합니다. `IF NOT EXISTS`로 서로 다른 구조를 조용히 덮어 가리지 않습니다. 일부 적용 상태라면 먼저 구조를 대조합니다.
4. 승인 후 새 테이블만 적용합니다. MySQL DDL은 자동 커밋될 수 있으므로 전체 SQL이 트랜잭션으로 되돌아간다고 가정하지 않습니다.
5. 원래 서버 설정·키를 보존하고, 카탈로그 자동 가져오기와 자동 스키마 변경을 끈 `ddl-auto=validate`로 개발 서버를 적용합니다. 별도 가상 계정으로 공유→반응→가져오기→완료·신고·차단을 검사합니다.
6. 기존 건강 기록·설정의 전후 보존을 확인합니다. 검증용 자료만 정리합니다.

문제가 생기면 이전 서버/앱 코드로 되돌리는 것을 우선합니다. 새 커뮤니티 테이블이나 건강 기록을 자동으로 삭제하지 않습니다. 테이블 삭제·자료 물리 정리는 별도 대상 확인과 승인이 필요합니다.
