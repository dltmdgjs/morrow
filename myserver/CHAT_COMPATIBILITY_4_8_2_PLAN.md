# 4.8.2 구현 전 분석 및 최소 변경 설계

2026-09-22. 첨부 요청 1,698줄을 읽고 production 수정 전에 작성했다.

## 기존 경로와 손실 지점

기존 `SpringAiChatGenerator`/StreamingGenerator는 동일한 system prompt, 역할을 유지한 대화 이력, Asia/Seoul 서버 날짜, 회원 바인딩 도구 팩토리를 사용한다. 질문을 받은 Main이 필요한 도구를 선택하고 자연어로 답했다. 실제 write tool은 없다. 도구는 체중/식단/운동/하루 기록/요약 5개 read와 공개 Knowledge read뿐이다.

4.8.1에서는 claim 후 Preflight가 Scope와 Knowledge Intent를 정하고, `@Primary AiCoachGuardedGenerator`가 항상 검토된 문장 카탈로그 기반 출력만 허용했다. 다음 충돌을 확인했다.

- APP_HEALTH_SUPPORT 고정 응답으로 RECORD_ACTION의 운동/시간 정보가 손실됨.
- `!personal || REQUIRED`가 일반 건강 질문에 무조건 근거를 요구함.
- `오늘`만으로 PERSONAL 분류되어 활동 아이디어에도 불필요한 개인 도구가 열림.
- KnowledgeQueryPolicy의 Java/code 규칙이 건강 배경 설명을 다시 OOD 처리함.
- 이전 USER의 Fast Scope만 재사용하고 strengthening/며칠/메뉴/러닝 표현을 놓쳐 후속 의도가 손실됨.
- 개인 사실 카탈로그는 음식명을 최종 문장에 쓰지 않으므로 개인 기록 기반 메뉴 제안에 적합하지 않음.

## 요청된 12문장 비교

현재 경로는 코드에 근거한 정적 분석이며 분류기 응답을 실행해 측정한 수치가 아니다. 변경 후 표는 구현 목표다. Main/Health/Knowledge/Embedding/Vector 순으로 호출을 표기하며 `+`는 1회 이상, `선택`은 기존 모델 판단이다.

| 질문 | 현재 Scope / 문제 | 목표 Chat Intent / Knowledge Intent | 목표 호출 M/H/K/E/V | 고정 응답 |
| --- | --- | --- | --- | --- |
| 안녕 | APP, 고정 인사 | GREETING / NOT_REQUIRED | 0/0/0/0/0 | 짧은 인사만 허용 |
| 오늘 뭐 먹지? | UNCERTAIN, 일반 건강이어도 근거 부족 | CASUAL_COACHING / NOT_REQUIRED | +/0/0/0/0 | 아니오 |
| 저녁 메뉴 추천해줘 | UNCERTAIN, 메뉴 어휘 누락 | CASUAL_COACHING / NOT_REQUIRED | +/0/0/0/0 | 아니오 |
| 오늘 운동 뭐 할까? | PERSONAL, RAG 강제 | CASUAL_COACHING / NOT_REQUIRED | +/0/0/0/0 | 아니오 |
| 운동 기록해줘 | 분류기 APP이면 대상을 다시 질문 | RECORD_ACTION / NOT_REQUIRED | +/0/0/0/0 | 아니오 |
| 러닝 30분 기록해줘 | 의도·정보 보존 없음 | RECORD_ACTION / NOT_REQUIRED | +/0/0/0/0 | 아니오 |
| 이번 주 운동 기록 알려줘 | PERSONAL, 사실 문장만 출력 | PERSONAL_RECORD_QUERY / NOT_REQUIRED | +/+/0/0/0 | 아니오 |
| 체중 기록 보여줘 | PERSONAL, 사실 문장만 출력 | PERSONAL_RECORD_QUERY / NOT_REQUIRED | +/+/0/0/0 | 아니오 |
| 오늘 먹은 기록 보고 저녁 추천해줘 | 분류기 의존, 메뉴 제안 불가 | PERSONAL_COACHING / NOT_REQUIRED | +/+/0/0/0 | 아니오 |
| 성인은 일주일에 얼마나 운동해야 해? | GENERAL + RAG | KNOWLEDGE_QUESTION / REQUIRED | +/0/+/+/+ | 근거 실패 시만 |
| 내 운동량을 공식 기준과 비교해줘 | PERSONAL + RAG | PERSONAL_KNOWLEDGE_COMPARISON / REQUIRED | +/+/+/+/+ | 근거 상태에 맞게 |
| 다익스트라 알려줘 | OOD 차단 | UNKNOWN / OUT_OF_SCOPE | 0/0/0/0/0 | 예 |

## 변경 책임과 경계

1. Scope는 명백한 OOD/의료 고위험/지시 우회를 차단한다. 불명확 입력·분류기 장애는 안전하게 제한하되 명확한 정상 대화를 UNKNOWN으로 만들지 않는다.
2. 새로운 ChatIntent 결정은 안전 판정 이후 수행한다. intent, 개인 기록 필요 여부, 기록 대상, 제한된 continuation과 공식 공개 주제를 request-local로 보존한다. 로그에는 enum/boolean만 남긴다.
3. Knowledge 필수가 아닌 경로는 공개 검색 callback 자체를 노출하지 않는다. 일반 메뉴·활동·앱 안내·기록 입력 대화에는 건강 read tool도 노출하지 않아 불필요 조회를 방지한다.
4. Casual/personal coaching은 기존 자연어 prompt·이력·회원 read callback을 재사용하는 대화 adapter로 복원한다. read tool이 없는 기록 저장 요청에 성공했다고 말하지 않고 기존 기록 화면으로 안내한다. 공식 출처/정밀 처방형 수치는 출력 검증으로 제한한다.
5. 공식 질문과 개인+공식 비교는 4.8.1 Grounded path를 유지한다. 후보/Source/Section/숫자 검증과 검증 후 SSE도 유지한다.
6. OOD 요청 행위 정책은 공유해 Scope와 직접 Knowledge 검색 방어가 서로 다른 결정을 하지 않게 한다. 단순 Java/code 존재만으로 거절하지 않는다.
7. 짧은 후속 질문은 직전 USER 의도와 연결하되 현재 명시적 OOD/의료/지시 우회가 우선한다. 원문 history는 기존처럼 모델에 전달하고 embedding에는 고정 공개 개념만 보낸다.

## 검증 계획

- 기존 4.8.1 81/40문항·HOLDOUT 원본과 보고서 유지. 기존 HOLDOUT을 새 성능 주장용으로 다시 사용하지 않는다.
- 새로운 한·영 Chat Compatibility dataset으로 Scope→Intent→검색 정책→실제 callback→최종 응답 경로를 평가한다. 고정 mock Provider 회귀와 실제 Provider E2E 수치를 구분한다.
- Android 제품 소스 변경 0을 목표로 새 격리 harness에서 A–P와 한·영 후속 턴을 수행한다. turn별 새 userMessageId를 확인하여 이전 assistant를 완료로 오인하지 않는다.
- 계측에 chatIntent/knowledgeIntent/healthToolNames/continuation을 추가한다. 사용자 질문·도구 원문·credential은 감사 로그에 기록하지 않는다.
- Spring 전체, Android JVM/필요 기기/assembleDebug, Auth/SSE/멱등성/도구/grounding 회귀 후 35항목 보고서를 작성한다.

DB 비밀번호·계정·실행 설정·PostgreSQL·pgvector·corpus·embedding model·retrieval threshold는 변경하지 않는다. write tool/새 화면/4.9 기능을 추가하지 않는다. 실제 API 시험 서버와 격리 앱만 사용하며 원래 8080 서버와 앱 데이터를 건드리지 않는다.

API 설정 참고: 기존 tool allowlist와 순차 tool 실행 설정을 유지하는 데 [OpenAI Function calling 문서](https://developers.openai.com/api/docs/guides/function-calling)를 확인했다. 모델은 기존 gpt-5.4-mini를 유지한다.

## 2026-09-24 실제 앱 검증에서 추가 보완

- 첫 24턴 실측에서 일반 대화/기록 안내는 성공했으나, 개인 조회 2건은 기존 Context를 보고 모델이 도구를 생략했다. 출력 검증이 이를 차단했으므로 잘못된 개인 답변은 전송되지 않았다. 프롬프트만으로 최신 조회를 보장하지 않고 첫 personal provider 요청에 `tool_choice=required`, 내부 자동 실행 비활성화를 사용한다. 반환된 단일 도구를 해당 회원·해당 attempt의 allowlist에서만 실행한 뒤, 후속 요청은 기존 `auto`로 전환한다. shared 5회 예산과 검증 후 SSE는 유지한다.
- 실제 자연어 답변 검토에서 ‘이번 주’를 rolling 7일과 혼동한 사례를 발견했다. Asia/Seoul의 월요일 기준 `calendarWeekStart`를 명시하고, 요청 기간과 오래된 Context의 기간이 다르면 최신 도구 결과를 사용하도록 보완했다.
- fixture 회귀와 실제 Provider 실측은 분리한다. 테스트 패턴 통과를 모든 자연어 의미 정확성의 보증으로 해석하지 않는다. 실패 실측도 별도 보존한다.
