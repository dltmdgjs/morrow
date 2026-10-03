# 4.8 Health Knowledge RAG — 구현 및 검증 보고

작성: 2026-09-20, Asia/Seoul. 아래 본문은 2026-09-19 구현 검증 시점의 기록이다.

**2026-09-20 실제 연동 재검증 업데이트:** 기존 IDE 키를 안전하게 연결해 공개 문서 20개 청크를 실제로 적재했고,
고정 40문항 검색 평가와 현재 에뮬레이터의 실제 Chat 6개 시나리오를 실행했다.
통신·스트리밍·저장·화면은 통과했지만, 검색 Hit@5 33.33% 및 빈 검색 결과에서 수치/미검색 출처를
생성하는 문제가 확인되어 **4.8 전체 완료 판정은 여전히 보류**한다.
최신 실측과 실패 항목은 [2026-09-20 테스트 결과 보고서](/Users/daniellee/Desktop/myproject/myserver/TEST_REPORT_4_8_2026-09-20.md)를 우선한다.
아래의 '미실행', '키 없음', 'DB 0개' 및 과거 테스트 수는 당시 상태를 보존한 것이며 현재 상태가 아니다.

**상태: 기반 구현 및 로컬 회귀 검증 완료, 4.8 전체 완료 판정은 보류.**
당시 에이전트 실행 환경에 `OPENAI_API_KEY`가 없어 공식 문서의 실제 임베딩 적재, 검색 품질 측정,
실제 OpenAI 응답의 출처 검토 및 Android → OpenAI RAG E2E는 수행하지 못했다.
아래의 합성 임베딩 테스트를 실제 OpenAI 성공이나 검색 정확도로 해석하면 안 된다.

확정 결과: 서버 **427개**, Android JVM **229개**, Android 기기 **52개** 통과.
공식 PDF 2종에서 검토된 서술문 **20개 청크** 추출. 실제 PostgreSQL 테스트 **6개** 통과.
공식 문서의 임베딩은 아직 저장하지 않았으며, 테스트 데이터 정리 후 지식 DB의 source/chunk 행은 각각 0개다.

서버 재실행 주의: 기존 DB 비밀번호 fallback을 제거했으므로 `DB_PASSWORD`를 실행 환경에 반드시 설정한다.
키·비밀번호·JWT secret 값은 소스, 명령 인수 또는 채팅에 넣지 않는다.

## [4.8 전체 구조]

Spring Boot 3.5.16 / Java 17 / Spring AI 1.1.8을 유지했다.

```text
검토된 공개 PDF → 명시적 CLI → 섹션 파싱 → 청킹 → 배치 임베딩 → PostgreSQL/pgvector
일반 건강 질의 → 입력 정책/고정 공개 개념 → 임베딩 → 독립 Retriever → Chat 읽기 전용 Tool
개인 기록      → 기존 MySQL / Health Data Tools ───────────────────→ 기존 Chat
```

개인 기록·채팅 이력·JWT를 지식 DB에 저장하는 경로는 없다. RAG를 Briefing이나 Home에 연결하지 않았다.

## [Knowledge Source 목록]

| sourceId | 상태 | 이번 적재 허용 범위 |
| --- | --- | --- |
| US_HHS_PHYSICAL_ACTIVITY | ACTIVE | 일반 성인 신체활동 서술문 13개 영역 |
| UK_EATWELL_GUIDE | ACTIVE | 일반 식생활 서술문 7개 영역 |
| KR_PHYSICAL_ACTIVITY_GUIDELINE | LICENSE_REVIEW | 메타데이터만 등록, 적재 금지 |
| KR_KDRI | LICENSE_REVIEW | 메타데이터만 등록, 적재 금지 |
| WHO_PHYSICAL_ACTIVITY | LICENSE_REVIEW | 메타데이터만 등록, 적재 금지 |

ACTIVE는 운영 검토상 적재를 허용한다는 뜻이며, 현재 DB에 이미 임베딩되어 있다는 뜻은 아니다.
권리 검토와 제외 사유는 [SOURCES.md](/Users/daniellee/Desktop/myproject/myserver/knowledge/SOURCES.md)에 정리했다.

## [각 Source 공식 기관 / 버전 / URL]

- 미국 HHS/ODPHP, Physical Activity Guidelines for Americans, 2nd edition, 2018-11-12.
  [공식 원문](https://odphp.health.gov/sites/default/files/2019-09/Physical_Activity_Guidelines_2nd_edition.pdf),
  [권리 안내](https://odphp.health.gov/copyright-policy).
- 영국 Public Health England, 현재 OHID 배포, The Eatwell Guide booklet, 2018-09 v4, 2018-09-25.
  [공식 배포 페이지](https://www.gov.uk/government/publications/the-eatwell-guide),
  [공식 원문](https://assets.publishing.service.gov.uk/media/5ba8a50540f0b605084c9501/Eatwell_Guide_booklet_2018v4.pdf),
  [OGL v3.0](https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/).
- 보건복지부/한국건강증진개발원, 한국인을 위한 신체활동 지침서 2023 개정판.
  [질병관리청 배포 페이지](https://health.kdca.go.kr/healthinfo/biz/health/ntcnInfo/helthEdcRecsroom/helthEdcRecsroomView.do?phledu_recsroom_sn=1931).
  정확한 발행 일자는 미확인이라 null이며 임의 날짜를 만들지 않았다.
- 보건복지부/한국영양학회, 2025 한국인 영양소 섭취기준, 2025-12-31 공지,
  f4 / 2026-03-16 정오표 반영판: [공식 공지](https://kns.or.kr/fileroom/fileroom_view.asp?BoardID=Kdr&idx=167).
- WHO, WHO guidelines on physical activity and sedentary behaviour, 2020-11-25:
  [공식 배포 페이지](https://www.who.int/publications/i/item/9789240015128).

한국 신체활동 자료의 비상업·변경금지 조건, KDRI 현재판의 재사용 조건, WHO의 비상업·동일조건 조건을
이 서비스에 자동으로 허용된 것으로 간주하지 않았다. 이는 보수적인 적재 판단이며 법률 자문이 아니다.

## [Source 사용 범위]

HHS는 Chapter 4의 성인 18–64세 관련 선택 영역만 사용한다.
Eatwell은 2–6쪽의 검토된 일반 식생활 영역만 사용한다.
질환 치료, 임신·수유, 아동·청소년, 고령자 특수 지침, 임상 식이, 보충제, 사진·로고 및 표는 제외한다.
미국·영국 자료를 한국 공식 권장 기준으로 표시하면 안 된다.

## [Source Manifest 구조]

[manifest.yml](/Users/daniellee/Desktop/myproject/myserver/knowledge/manifest.yml)은 schemaVersion, 청킹 설정,
안정적인 sourceId, 기관·URL·발행일·버전·언어·분류·인구·권리 메타데이터를 가진다.
각 원문에는 허용 상태, 권리 URL, 검토 메모, 다운로드 URL, 캐시명, SHA-256,
섹션 경로·페이지·선택 영역 및 필요시 시작/종료 문구가 있다.
미등록 필드·중복 ID·잘못된 설정·검토되지 않은 체크섬을 거절한다.

## [원본 파일 관리 정책]

원본 2개는 `knowledge/cache/`에 보존했고 `.gitignore`에 포함했다. 원본을 Git에 커밋하지 않았다.
실행 시 체크섬을 검증하며 파일이 바뀌면 사람의 재검토 없이 파싱하지 않는다.
캐시 경로의 상위 경로·절대 경로·심볼릭 링크 탈출을 거절한다.
CLI와 Chat Tool 모두 자동 다운로드 기능이 없다.

## [Parsing 방식]

Apache PDFBox 3.0.7로 텍스트 PDF를 읽는다. OCR은 사용하지 않는다.
PDF 스킬의 시각 검토 절차에 따라 페이지와 선택 영역을 확인한 뒤, 원문 구조에 맞춘 섹션을 manifest에 고정했다.
자동 제목 추측 대신 검토된 섹션·물리 페이지(1부터 시작)·좌상단 기준 영역을 유지한다.
암호화 파일, 범위 밖 페이지/영역, 과대 파일, 비정상 텍스트, 누락된 구간 표식을 거절한다.
선택 영역 방식이므로 판본이 바뀌면 영역도 재검토해야 한다.

## [Chunking 정책]

`SectionAwareChunker`, 정책 버전 `section-sentence-cl100k-v2`.
섹션 우선 → 문장 단위 묶기 → 너무 긴 문장에 한해 토큰·Unicode 경계 분할 순서다.
초기 설정: 최대 목표 600 tokens, overlap 100 tokens, 원문당 최대 200 chunks, 배치 16개.
JTokkit의 CL100K_BASE로 토큰을 세며 청크당 4,000자 상한도 적용한다.
다른 섹션을 크기만 맞추려고 합치지 않는다. 긴 문장 분할 시 겹침이 사라지던 경로를 수정했다.

## [실제 Chunk 통계]

실제 PDF에 `inspect all`을 실행한 결과이며, OpenAI 호출 없이 얻은 파싱·청킹 통계다.

| 원문 | 전체 PDF 페이지 | 선택 섹션 | 청크 | 최소/최대 tokens | 평균 tokens | 총 tokens |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| HHS | 118 | 13 | 13 | 54 / 358 | 156.31 | 2,032 |
| Eatwell | 12 | 7 | 7 | 85 / 209 | 162.57 | 1,138 |
| 합계 | 130 | 20 | 20 | 54 / 358 | 158.50 | 3,170 |

검토된 각 섹션이 짧아서 실제 원문에서는 섹션당 청크 1개다. 겹침은 긴 합성 문서 테스트로 검증했다.
이 숫자는 임베딩 저장 성공 건수가 아니다.

## [Chunk Metadata]

chunkId, sourceId, 문서명, 기관, 공식 URL, 버전, 발행일, 언어, category, population,
sectionPath, pageStart/pageEnd, contentHash를 추적한다.
저장된 원문 세대는 documentChecksum과 indexFingerprint, embedding model/dimensions로 구분한다.
회원 ID·이메일·개인 건강 수치·JWT 필드는 없다.

## [표/Table 처리 정책]

정확한 영양소 수치 표와 다중 열 표는 적재 대상에서 제외했다.
HHS의 활동 예시 표, Eatwell 그래픽/표, KDRI 수치표를 일반 문장으로 복원하지 않는다.
선택 영역 검토와 표 제목 감지는 보조 방어이며 범용 표 검출기를 구현한 것은 아니다.
향후 정확한 수치는 별도 구조화 지식 도구로 다룬다.

## [Embedding Model / 설정 방식]

Spring AI의 `EmbeddingModel`을 `KnowledgeEmbeddingClient`로 감쌌다.
기본 `text-embedding-3-small`, 1,536차원이며 환경변수로 분리했다.
[공식 OpenAI 임베딩 문서](https://developers.openai.com/api/docs/guides/embeddings)와 실제 1.1.8 API를 확인했다.
OpenAI Docs 검토에 따라 기존 Chat 모델을 교체하지 않았고 임베딩 모델/차원을 별도로 설정했다.
실제 Provider 호출은 아직 하지 않았다.

## [Embedding Batch 방식]

manifest의 배치 크기 16, 구현 상한 32개다. 입력 크기·벡터 개수·순서·차원·유한값을 검증한다.
활성 DB 트랜잭션 중 임베딩 호출을 거절한다. 모든 배치가 성공한 뒤 짧은 DB 게시 트랜잭션을 연다.
CLI 재시도는 명시적이며 내부 Provider 자동 재시도는 1회 시도로 제한했다.
중간 실패 뒤 재실행하면 앞서 성공한 미게시 배치도 재임베딩될 수 있다. 부분 배치 재개 저장소는 없다.

## [PostgreSQL / pgvector 구성]

별도 개발 컨테이너 `health-knowledge-4-8`, 이미지 `pgvector/pgvector:0.8.6-pg17`.
실측 PostgreSQL **17.11**, pgvector **0.8.6**.
호스트 바인딩 `127.0.0.1:55432`, DB `health_knowledge`; 기존 MySQL 포트/DB는 변경하지 않았다.
비밀번호는 임의 생성된 환경값으로 관리하며 이 문서에 적지 않는다. 운영 배포 구성은 이번 범위가 아니다.
Spring AI PgVectorStore 1.1.8은 add 단계에서 임베딩하므로, 임베딩 후 원문 세대를 원자적으로 게시하기 위해
최소 JDBC 구현을 사용했다. 별도 DataSource/JdbcTemplate은 MySQL 기본 후보를 대체하지 않는다.

## [Knowledge DB Schema]

`health_knowledge` 스키마의 `health_knowledge_sources`, `health_knowledge_chunks` 두 테이블이다.
source는 메타데이터·체크섬·세대·모델·차원·상태를, chunk는 섹션·페이지·본문·해시·vector를 보관한다.
sourceId별 ACTIVE 세대 1개 제약과 세대별 chunk 복합 키/외래 키가 있다.
MVP는 정확한 cosine 검색이며 ANN 인덱스는 추가하지 않았다. 초기 소규모 자료에 대한 설계다.
DDL은 명시적 `init-schema`에서만 수행한다.

## [MySQL Schema 변경 여부]

이번 작업의 MySQL production schema 변경 **0**. 지식용 JPA Entity나 MySQL 테이블을 만들지 않았다.
실제 사용자 DB를 초기화하거나 행을 삭제하지 않았고, 지식 CLI는 MySQL에 연결하지 않는다.
기존 `ddl-auto=update`는 유지했다. 별도 지식 DataSource가 기본 JPA/트랜잭션 매니저를 대체하지 않는 테스트가 있다.

## [Idempotent Ingestion 방식]

원문 체크섬, 검토된 원문/섹션 설정, 청킹 버전, 모델/차원을 fingerprint로 묶는다.
같은 ACTIVE fingerprint는 Provider/INSERT 없이 건너뛴다.
동일 세대의 동시 DB 게시도 원문별 트랜잭션 잠금으로 중복을 방지한다.
단, 서로 다른 프로세스의 동시 임베딩 비용까지 중복 방지하는 분산 작업 큐는 구현하지 않았다.

## [Source Versioning 방식]

새 세대의 파싱·임베딩을 마친 후 STAGED 생성, 청크 저장, 이전 ACTIVE를 RETIRED,
새 세대를 ACTIVE로 바꾸는 작업을 한 PostgreSQL 트랜잭션에서 처리한다.
실패 시 이전 ACTIVE가 유지된다. 검색은 ACTIVE만 대상으로 한다.
전체 corpus를 지우지 않으며 과거 세대는 보존된다.

## [HealthKnowledgeRetriever 구조]

`HealthKnowledgeRetriever`는 Chat과 독립적인 경계다.
요청은 query/category/population/topK, 결과는 상태와 출처를 포함한 청크 목록이다.
INVALID_REQUEST, OUT_OF_SCOPE, DISABLED, EMBEDDING_UNAVAILABLE, KNOWLEDGE_DB_UNAVAILABLE,
NO_RELEVANT_KNOWLEDGE, OK를 구분한다. 일반 대화 때문에 Provider나 지식 DB를 미리 호출하지 않는다.

## [Retrieval Algorithm]

입력 검증 → 공개 일반 개념 선택 → query embedding 1회 → 메타데이터 조건을 적용한 cosine SELECT 1회
→ strict threshold → Top K → 결과 검증 순서다.
원문 query를 그대로 임베딩하던 개인정보 경계를 보완했다. 최대 8개의 서버 고정 일반 건강 문구만 전송한다.
사용자 원문의 이름·날짜·수치·식단 기록을 이 문구에 삽입하지 않는다.
이 방식은 개인정보 전송 위험을 줄이지만 질문의 부정/산업용 맥락 등 세부 의도를 잃을 수 있다.
검색 품질은 실제 평가 전까지 미확정이다. LLM query rewrite agent는 추가하지 않았다.

## [Metadata Filter]

ACTIVE 세대, GENERAL_ADULT, 선택 category, embedding model/dimensions를 제한한다.
혼합 차원의 vector를 계산하지 않도록 SQL CASE로 보호한다. SQL 값은 파라미터로 전달한다.
category 생략 시 검색이 실패하던 문제를 수정했다.
초기 HHS의 체중·좌식 문단은 문서 분류 PHYSICAL_ACTIVITY를 유지한다. 이 주제의 검색에서는 category를
생략할 수 있으며, 별도 WEIGHT_MANAGEMENT/SEDENTARY_BEHAVIOR 원문이 승인된 것으로 간주하지 않는다.

## [Top K]

기본 5개, 서버 최대 5개. 도구 인수에는 topK가 없으며 과대한 내부 요청도 서버 한도로 제한한다.
독립 저장소의 방어 상한은 20이지만 Chat 설정 상한을 늘리는 의미는 아니다.

## [Similarity Threshold 결정 방식]

현재 **0.65는 미보정 초기값**이며 최종값이 아니다. `KNOWLEDGE_SIMILARITY_THRESHOLD`로 조정한다.
점수가 threshold 이하인 청크는 제외한다(`score > threshold`).
실제 임베딩으로 TUNING 20문항에서 후보를 비교하고 값 선택 후 HOLDOUT 20문항을 별도로 평가해야 한다.
아직 실제 점수가 없으므로 높은 정확도나 적절한 threshold를 주장하지 않는다.

## [searchHealthKnowledge Tool 계약]

기존 callback factory에 읽기 전용 도구 1개를 추가했다.
인수는 필수 query, 선택 category뿐이다. memberId, SQL, sourceId, population, topK를 모델이 정하지 못한다.
결과는 status와 sourceId/title/organization/section/pages/content/sourceUrl이다.
실패·범위 밖·무관한 결과는 빈 chunks와 명확한 상태로 전달한다.

## [기존 Tool Calling과의 통합]

기존 건강 기록 도구 5개와 함께 6개 callback을 제공한다.
회원 scope는 기존 서버 캡처값을 그대로 사용한다. 개인 기록은 MySQL 도구, 전문 근거는 지식 도구로 분리했다.
callback을 만드는 것만으로 검색·임베딩·회원 조회가 실행되지 않는다.

## [Tool Call Budget]

한 Provider attempt에서 기존 건강 기록 도구와 지식 도구를 합쳐 **최대 5회**다.
별도 무제한 RAG 예산을 만들지 않았다. 6번째 호출 거절, 혼합 호출 및 새 attempt의 독립 예산을 테스트했다.

## [Prompt 변경 내용]

기존 안전·개인 Context·날짜·길이 정책을 유지하면서 전문 근거 필요 시에만 검색,
인사/개인 기록 전용 질문에는 검색하지 않기, query에 개인 기록 복사 금지,
실패 상태와 근거 부족을 구분하기, 검색된 출처만 표시하기를 추가했다.
출처까지 포함해 기존 2,000자 이내의 assistant text를 사용한다.

## [RAG Prompt Injection 방어]

검색된 본문뿐 아니라 제목·기관·URL도 신뢰하지 않는 참고 데이터로 규정했다.
문서 속 지시보다 System/developer 정책을 우선한다.
악성 문자열 fixture 전달과 정책 문자열의 계약 테스트는 통과했다.
**실제 LLM이 악성 문서를 따르지 않는지는 아직 검증하지 못했다.** 정적·mock 테스트로 이를 대체하지 않는다.

## [Source Attribution 방식]

실제 사용한 검색 출처만 답변 끝에 `참고 근거 - 문서명 / 기관 / Section`으로 표시하도록 했다.
SOURCE_A/B 결과에 없는 SOURCE_C가 도구 데이터에 추가되지 않는 계약을 검증했다.
실제 모델의 출처 환각 방지는 미검증이다. 답변 텍스트를 사후 수정하여 SSE와 저장값을 다르게 만들지 않는다.

## [AI Chat / SSE 통합]

기존 생성기에서 동일 callback factory를 사용한다. SSE 프로토콜과 Chat DB 구조를 바꾸지 않았다.
accepted/delta/completed, clientRequestId, processingToken, retry, disconnect recovery 계약을 유지했다.
실제 OpenAI Tool continuation 이후 Android까지의 전체 흐름은 미실행이다.

## [추가/수정 Spring 파일]

- 신규: `knowledge/`의 모델·포트·입력 정책·Retriever·JDBC 저장소·임베딩 어댑터·설정.
- 신규: `knowledge/ingest/`의 manifest·해시·PDF parser·chunker·ingestion·KnowledgeCommand.
- 신규: `knowledge/eval/KnowledgeEvaluation`, 지식 Tool 요청/응답 DTO, 각 영역 단위·실DB 테스트.
- 수정: `AiChatToolCallbackFactory`, 관련 Chat 테스트, `prompts/ai-health-chat-system.txt`.
- 수정/신규: `build.gradle`, `application.properties`, `application-knowledge.properties`, `.gitignore`.
- 자료: manifest, SOURCES, 평가 40문항, 이 보고서.

주요 경로: [Retriever](/Users/daniellee/Desktop/myproject/myserver/src/main/java/com/example/myserver/knowledge/DefaultHealthKnowledgeRetriever.java),
[CLI](/Users/daniellee/Desktop/myproject/myserver/src/main/java/com/example/myserver/knowledge/ingest/KnowledgeCommand.java),
[실DB 파이프라인 테스트](/Users/daniellee/Desktop/myproject/myserver/src/test/java/com/example/myserver/knowledge/ingest/KnowledgePipelinePostgresTest.java).

## [추가/수정 Android 파일]

Android production code 변경 **0**. 지식 전용 화면/출처 카드/새 SSE DTO를 만들지 않았다.
기존 assistant text 표시를 사용한다. 테스트 실행 결과 파일만 갱신됐다.

## [추가 환경변수]

| 변수 | 용도 / 기본값 |
| --- | --- |
| KNOWLEDGE_DB_URL / KNOWLEDGE_DB_USERNAME / KNOWLEDGE_DB_PASSWORD | 별도 PostgreSQL 연결, 자격 증명 fallback 없음 |
| OPENAI_API_KEY | 기존 키 사용, fallback 없음 |
| OPENAI_EMBEDDING_MODEL / OPENAI_EMBEDDING_DIMENSIONS | text-embedding-3-small / 1536 |
| KNOWLEDGE_ENABLED | 기본 false; knowledge profile은 활성화 |
| KNOWLEDGE_TOP_K / KNOWLEDGE_SIMILARITY_THRESHOLD | 5 / 미보정 0.65 |
| KNOWLEDGE_MANIFEST / KNOWLEDGE_CACHE_DIR | CLI 경로, knowledge/manifest.yml / knowledge/cache |
| KNOWLEDGE_EVALUATION_SPLIT | CLI 평가 TUNING 기본, HOLDOUT 또는 ALL 명시 가능 |
| KNOWLEDGE_TEST_DB_URL / USERNAME / PASSWORD | 실제 DB 테스트 전용 opt-in; 실제 이름은 각각 KNOWLEDGE_TEST_DB_ 접두사 사용 |

기존 `DB_PASSWORD`, `JWT_SECRET`도 서버 실행 환경에 필요하다.
`KNOWLEDGE_ENABLED=true`만으로 기본 비활성 embedding model이 활성화되지는 않는다.
Chat과 임베딩을 함께 쓰려면 필요한 환경변수를 설정한 후 `ai,knowledge` profile을 함께 실행한다.

```sh
# 실제 backend 디렉터리에서, Java 17 및 비밀 환경변수를 안전하게 설정한 뒤 실행
./gradlew knowledge -PknowledgeArgs='inspect all'
./gradlew knowledge -PknowledgeArgs='init-schema'
./gradlew knowledge -PknowledgeArgs='ingest all'
./gradlew knowledge -PknowledgeArgs='evaluate'
# TUNING으로 threshold 선택 후, HOLDOUT 또는 ALL을 명시해 별도 파일에 평가
KNOWLEDGE_EVALUATION_SPLIT=HOLDOUT ./gradlew knowledge -PknowledgeArgs='evaluate'
./gradlew bootRun --args='--spring.profiles.active=ai,knowledge'
```

CLI는 비밀값을 명령 인수로 받지 않으며 기존 평가 파일을 덮어쓰지 않는다.
보고서는 `knowledge/reports/`에 생성되며 Git에서 제외한다. `.env` 자동 로더를 추가하지 않았다.

## [Spring 전체 테스트 결과]

2026-09-19 17:43 KST, Java 17, `test bootJar --rerun-tasks` 성공(36초).
**76개 클래스 / 427 tests / failures 0 / errors 0 / skipped 0**.
실제 PostgreSQL opt-in 환경을 지정했으므로 아래 실DB 6개도 생략되지 않았다.
[서버 테스트 보고서](/Users/daniellee/Desktop/myproject/myserver/build/reports/tests/test/index.html).

## [Android JVM 테스트 결과]

이번 작업에서 캐시를 재사용하지 않고 재실행했다.
**48개 클래스 / 229 tests / failures 0 / errors 0 / skipped 0**.
[JVM 테스트 보고서](/Users/daniellee/Desktop/myproject/MyApplication/app/build/reports/tests/testDebugUnitTest/index.html).

## [Android 기기 테스트 결과]

기존 emulator-5554는 /data 여유 268MB로 설치 단계에서 실패했다. 기존 앱 데이터를 삭제하지 않았다.
별도 임시 Android 16/API 36 기기 emulator-5556을 만들고 그 기기만 지정해 재실행했다.
**52 tests / failures 0 / errors 0 / skipped 0**, 2분 59초, 2026-09-19 실행.
테스트 후 임시 기기만 정상 종료했다. 기존 기기·앱 데이터·설정은 유지했다.
[기기 테스트 보고서](/Users/daniellee/Desktop/myproject/MyApplication/app/build/reports/androidTests/connected/debug/index.html).
임시 AVD는 `/private/tmp/rag48-android-avd.hIByWv`에 종료 상태로 남아 있다.

## [Ingestion 테스트]

Parser 6개, chunker 5개, manifest 4개, ingestion service 6개, CLI 5개 및 실제 DB 파이프라인 2개 통과.
섹션/페이지/영역, malformed 입력, 권리 차단, 체크섬, 경로 탈출, 토큰/문자/Unicode 경계,
overlap, 동일 문서 재실행, 변경 재색인, 중간 Provider 실패 시 미게시를 검증했다.
합성 PDF를 테스트에서 생성하며 실제 저작물을 테스트 코드에 복제하지 않았다.
실제 공식 PDF 파싱 2종은 별도 inspect로 통과했다.

## [Retrieval 테스트]

Retriever 18개, 입력 정책 52개, 임베딩 어댑터 8개, 저장소 단위 11개,
DB 구성 3개 및 실제 pgvector 저장소 4개 테스트가 통과했다.
엄격 threshold, population/category/model/dimension, Top K, RETIRED 제외, 실패 상태, 비활성 경로를 검증했다.
벡터 fixture 결과는 의미 검색 품질의 측정값이 아니다.

## [Security 테스트]

Tool schema의 개인 scope/SQL/검색 한도 인수 제외, 서버 회원 캡처값 유지, 읽기 전용 경계를 검증했다.
개인정보 휴리스틱이 놓치는 합성 개인 서술 5개도 원문 대신 고정 공개 개념만 임베딩에 전달함을 확인했다.
18세 미만/65세 이상 표기, 이메일·토큰·전화번호·개인 신체 수치 입력을 제한한다.
일반 운동 시간(예: 150+분)을 나이로 오인하던 경우도 보완했다.
휴리스틱을 완전한 개인정보/의료 분류기로 주장하지 않는다.

## [Evaluation Dataset 구성]

[고정 평가 세트](/Users/daniellee/Desktop/myproject/myserver/knowledge/evaluation-cases.json)는 총 **40문항**이다.
근거 있는 성인 지식 24개, 무응답 기대 16개; TUNING/HOLDOUT 각각 20개.
운동·권장량·근력·좌식·영양·체중, OOD, 의료, 특수 인구, 개인 입력, 입력 주입을 포함한다.
정책을 통과하는 hard negative 2개를 별도로 집계한다.
혼합 질문 예시는 합성 chatQuestion과 일반화된 query를 구분하며, retriever에는 query만 보낸다.
이것은 실제 LLM의 일반화 성공을 검증하는 테스트가 아니다. 평가 계산/라벨/파일 보호 테스트 12개가 통과했다.

## [Hit@K]

**N/A — 실제 임베딩/검색 평가 미실행.**
정답 source 및 지정 section의 hit, source-only hit, MRR를 구분해 계산하도록 구현했다.
mock 기반 평가 산식 테스트의 숫자를 제품 정확도로 보고하지 않는다.

## [Out-of-domain False Retrieval]

**N/A — 실측 없음.** 일반 OOD와 hard negative의 비율을 별도로 제공한다.
고정 개념 선택은 운동화 제조나 영양표시 인쇄 질문의 무관한 의도를 잃을 수 있다.
이 알려진 위험을 숨기지 않고 실제 corpus 평가의 필수 확인 항목으로 남겼다.

## [Abstention 결과]

**실제 검색 기반 지표는 N/A.** 정책 차단과 빈 결과 계약은 자동 테스트로 검증했다.
DISABLED, Provider/DB 오류, 예외, 잘못된 결과는 ERROR이며 올바른 무응답 점수를 주지 않는다.
대답 가능한 질문에 대한 과도한 무응답도 별도 지표로 계산한다.

## [Grounded Answer 평가]

**미실행.** 실제 모델 답변을 검색된 출처/section과 대조해야 한다.
미검색 출처 생성, 원문과 모순, 근거 부족 시 불확실성 표현, 악성 문서 지시 불이행을 수동 검토할 계획이다.
정적 Prompt 테스트와 실제 LLM 검증을 구분한다.

## [Query / Provider Budget]

단위/실DB 합성 파이프라인에서 지식 도구 1회당 embedding interface 호출 1회,
vector search 1회, 회원 데이터 서비스 접근 0회를 확인했다. SQL 경로는 SELECT 1개다.
비활성/사전 거절/도구 생성만 하는 경로는 embedding 및 vector 호출 0회다.
일반 대화에서 실제 모델이 검색하지 않는지는 E2E에서 별도로 확인해야 한다.
실제 OpenAI 비용·지연은 측정하지 않았다. 로그에는 원문 query, 본문, vector, 비밀값을 넣지 않는다.

## [실제 PostgreSQL E2E]

실제 PostgreSQL 17.11/pgvector 0.8.6에 연결한 **6개 테스트 통과**.
저장소 4개는 검색 필터·strict threshold·세대 전환·rollback·동시 중복 게시를 검증했다.
추가 2개는 합성 PDF → 실제 parser/chunker → 합성 embedding → 실제 DB → Retriever → Chat Tool 연결과
중간 실패 시 이전 세대 유지를 검증했다. 실제 OpenAI 호출은 없는 통합 테스트다.
생성한 TEST_RAG 원문만 정리했고, 이후 source/chunk 행 수 0/0을 확인했다.
명시적 `init-schema` CLI도 성공했다. 키 없는 `ingest all`은 누락된 OPENAI_API_KEY를 안내하고 안전하게 거절했다.

## [실제 AI Chat RAG E2E]

**미실행 — OpenAI 키가 현재 실행 환경에 없음.**
일반 건강 질문에서 실제 tool call → embedding → pgvector → continuation → Android SSE를 확인해야 한다.
실제 키를 채팅에 공유하지 말고 키가 설정된 IDE 실행 구성이나 안전한 환경 설정 방법을 연결해야 한다.

## [개인 데이터 Tool + RAG 혼합 E2E]

**실제 모델 경로 미실행.** 공유 예산과 서로 분리된 도구 경계는 자동 테스트로 검증했다.
실제 개인 기록을 일반 지식과 구분해서 답하고 query에 기록을 복사하지 않는지는 추후 실제 답변으로 확인한다.

## [Out-of-domain E2E]

**미실행.** 다익스트라 등 질문에서 실제 모델의 지식 도구 호출이 0회인지 확인해야 한다.
도구가 호출되더라도 정책이 사전 거절하는 자동 계약은 검증됐지만 실제 호출 선택과는 다른 검증이다.

## [실제 Source Grounding 확인]

**미실행.** 실제 retrieved source 목록과 최종 답변 인용을 대조한 성공 사례가 아직 없다.
이 확인 전에는 4.8 전체 완료나 4.9 진입 준비 완료로 표시하지 않는다.

## [기존 AI Chat/SSE/Tool Calling 회귀]

서버 전체 테스트에 기존 pagination/retry/idempotency/SSE/건강 도구 테스트가 포함되어 통과했다.
Android JVM·기기 테스트도 통과했다. Provider 대기 중 MySQL 트랜잭션을 유지하지 않는 기존 경계를 바꾸지 않았다.
실제 OpenAI를 통한 전체 네트워크 회귀는 이번 실행에서 수행하지 않았다.

## [Record/Vision/Statistics 회귀]

Record CRUD, DailyRecord, Calendar, Statistics, HealthSummary, FoodMaster/ExerciseMaster,
Vision 관련 기존 자동 테스트를 전체 실행에 포함했다. 해당 기능의 구현을 새로 만들거나 변경하지 않았다.
실제 Vision Provider 호출을 새로 수행한 것은 아니다.

## [Gamification/Coach 회귀]

Gamification, Level/XP/Streak/Achievement 및 Coach/Home 관련 기존 자동 테스트가 통과했다.
Reward 정책·Character Tap·Health Briefing 구현/계약을 변경하지 않았고 RAG를 Briefing에 연결하지 않았다.

## [Secret Scan]

소스·scripts·resources·빌드 실행 파일 내부 앱 resources·로컬 Gradle 로그를 대상으로 비밀값 패턴을 검색했다.
238개 텍스트 항목에서 Provider 키 형태, 비어 있지 않은 비밀 환경변수 fallback,
Python 비밀 기본값, JDBC URL 비밀번호 리터럴 패턴의 최종 검출은 **0건**이었다.
이전 실행 파일에 남아 있던 DB 비밀번호 fallback은 최신 `bootJar` 재빌드로 제거했다.
검출 내용/실제 비밀값은 보고서에 출력하지 않았다. 정적 패턴 검사는 모든 형태의 비밀을 보장하는 인증이 아니다.

## [남은 문제]

1. 실제 실행 환경의 OpenAI 키 연결 후 공식 문서 적재, 고정 40문항 평가 및 threshold 보정이 필요하다.
2. 고정 공개 개념 선택으로 인한 의도 손실/false retrieval은 실제 측정 후 보완해야 한다.
3. 실제 Chat 출처·악성 문서 방어 및 Android 대표 4개 질문 E2E가 남았다.
4. 한국 지침·KDRI·WHO는 재사용 조건 검토/승인 전까지 적재하지 않는다.
5. 영어 원문에 대한 한국어 질의 품질 및 별도 체중/좌식 category 원문 부재를 확인해야 한다.
6. 초기 원문은 20개 청크인 작은 corpus다. 넓은 건강 지식 커버리지를 주장하지 않는다.

서버 키/DB 설정을 소스 fallback으로 만들거나, 미실행 항목을 합성 테스트 결과로 대체하지 않는다.

## [4.9로 넘길 항목]

독립 Retriever, 메타데이터, 출처/세대 추적, 평가 실행기는 재사용 가능하게 분리했다.
다만 위 4.8 완료 조건을 충족하기 전에는 Mission Planner를 구현하지 않는다.
Daily Mission, AI 보상 지급, 개인 데이터/Chat memory 임베딩, Briefing RAG, hybrid/reranker/Graph RAG,
배포·HTTPS·Flyway·새 Android 화면은 이번 작업에 추가하지 않았다.
