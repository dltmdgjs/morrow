# 커뮤니티 사용자명·익명 표시 설계

## 정책과 보존

- 새 글·댓글은 `anonymous:false`를 명시한 경우에만 사용자명(`Member.name`)을 공개한다. `true` 또는 생략은 익명이다. 기존 글·댓글은 원본 행을 수정하지 않고 익명으로 표시한다.
- 게시글 익명 표시는 ‘익명’, 댓글은 게시글별 처음 참여한 시간순으로 ‘익명1, 익명2…’이다. 같은 사람은 같은 글에서 같은 번호를 유지한다. 삭제·차단·페이지 이동으로 재번호를 매기지 않는다.
- 생성 후 이름 공개 방식은 변경하지 않는다. 수정 요청에서 생략하면 보존하고, 다른 값을 보내면 409로 거절한다. 이전 요청의 식별자·해시 형식은 유지한다.
- 익명 응답에는 프로필 ID를 넣지 않는다. 기존 `nickname` 필드는 호환용 표시명이며 `anonymous:true`와 `id:null`을 함께 제공한다. 회원 ID·이메일·프로필 실제 이름은 익명 콘텐츠에 포함하지 않는다.
- 닉네임의 고유값·길이 제약이 있는 `CommunityProfile` 원본은 변경하지 않는다. 사용자명은 응답에서 조회한다. 이전 관계·기록 등 간접 추론을 포함한 완전한 익명성을 약속하지 않는다.

## ERD·저장

기존 계정/건강 기록/게시글/댓글/관계 표는 수정하지 않는다. 다음 세 표만 명시적 검토 후 추가한다.

| 표 | 키와 연결 | 용도 |
|---|---|---|
| community_post_identities | post_id PK/FK, anonymous | 새 글의 명시적 공개 방식. 행이 없으면 익명 |
| community_comment_identities | comment_id PK/FK, anonymous | 새 댓글의 명시적 공개 방식. 행이 없으면 익명 |
| community_anonymous_aliases | id PK, post_id FK, author_id FK, anonymous_number | UNIQUE(post_id,author_id), UNIQUE(post_id,anonymous_number). 번호 영구 보존 |

기존 모든 댓글(숨김·삭제 포함)의 `(post,author)` 첫 `(created_at,id)` 순서를 순위 매겨 별칭만 채운다. 원본 댓글·게시글·계정은 갱신하지 않는다. 새로운 번호 배정은 기존 회원 잠금 → 게시글 잠금 안에서 진행한다. 입력·재전송·한도 검사를 통과한 댓글을 저장하면서 별칭을 조회하고, 없으면 해당 글의 MAX(number)+1을 트랜잭션 안에서 배정한다.

익명 글 숨김과 익명 댓글 참여자 숨김은 기존 `community_relations`의 `HIDE_POST`(post_id), `HIDE_ANON`(별칭 id) 종류로 저장한다. 실제 작성자 전역 차단으로 변환하지 않는다. 기존 `BLOCK` 의미는 유지한다.

## API·DTO

기존 인증·자기 회원 경로를 유지한다.

- 글/댓글 작성 요청: 선택 `Boolean anonymous`. 생략된 구형 요청은 기존 해시 그대로 익명 생성. 명시된 값만 해시에 추가한다.
- 글/댓글 수정 요청: 선택 `Boolean anonymous`; 기존 공개 방식과 다르면 409.
- `Author`: `{id, nickname, anonymous}`. 익명은 id=null. `Me`는 본인에게만 `username`을 추가한다.
- 공개 작성자 프로필·팔로우는 활성 글 또는 활성 글의 댓글에서 명시적으로 사용자명을 공개한 계정만 허용한다(본인 조회 제외). 팔로잉 피드는 익명 글을 DB 페이지 구성 전에 제외하고 공개 글 수는 사용자명 글만 집계한다.
- 모임 운영자: 사용자명 게시물이 있는 경우에만 사용자명/공개 프로필 ID를 제공하며, 그렇지 않으면 `{id:null,nickname:'익명 운영자',anonymous:true}`.
- PUT posts/{id}/hidden `{active}` → 200 `{active}`: 익명 게시글만 본인 목록에서 숨김. 자신의 글은 거절한다.
- PUT comments/{id}/anonymous-hidden `{active}` → 200 `{active}`: 해당 글 안에서 익명 참여자의 댓글만 숨김. 자신의 댓글은 거절한다.
- GET hidden: `{entries:[{id,kind,postId,label}]}`. id는 본인 관계 행의 해제 핸들이다. kind는 POST/ANONYMOUS_COMMENTS/AUTHOR. 실제 프로필 ID·이름을 익명/구형 차단 항목에 노출하지 않는다.
- DELETE hidden/{entryId}: 본인 관계·허용 종류 확인 후 204. 타인의 핸들은 404.
- 기존 blocks API는 명시적으로 사용자명이 공개된 작성자만 반환한다. 신고·관리 응답에도 게시글/댓글 마스킹을 재사용한다.

## 계층과 패키지

Controller(인증된 회원 경로·DTO 검증) → CommunityService(공개 방식, 잠금, 소유권, 재전송, 응답 마스킹) → 기존/추가 Repository(필터를 페이지 이전 적용·별칭 조회) → JPA Entity → 세 새 DB 표.

도메인·저장소는 `domain.community`/`repository.community`에 추가한다. DTO는 기존 `CommunityDtos`, 공개 작성자·팔로잉 정책은 `CommunitySocialService`에 적용한다. API는 기존 경로를 보존하고 숨김 관리 경로만 추가한다. 원본 행을 읽는 메서드가 아니라 모든 외부 DTO 생성 경로에서 같은 공개 방식 정책을 사용한다.

## 배포·되돌림·검증

- 앱 시작의 DDL 자동 변경·데이터 가져오기는 금지한다. 백업·기존 표 지문 대조 → 일회용 MySQL에서 세 CREATE와 별칭 채우기 검증 → 사용자 승인 후 개발 DB 적용 → validate 모드 시작 순서다.
- 익명 자료가 생긴 이후에는 익명을 모르는 이전 서버로 되돌리면 작성자 ID가 노출된다. 생성 기능만 끄고 읽기 마스킹을 유지하는 호환 서버로 되돌리거나 앞으로 수정한다. 새 표와 사용자 자료를 자동 삭제하지 않는다.
- 검사는 가상 계정으로만 한다. 생략/명시 요청, 기존 해시, 재전송, 익명 ID 차단, 중첩 신고, 변경 불가, 번호 첫 참여/동시 요청/삭제/페이지 이동, 팔로잉·프로필 게이트, 숨김 범위·소유권·차단 원본 보존, 원본 건강 기록 불변을 포함한다.
