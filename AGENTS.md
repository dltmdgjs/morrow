# AGENTS.md

## Git 작업 규칙

Codex는 코드 작업을 완료한 뒤 아래 절차를 따른다.

1. 변경된 파일과 `git diff`를 확인한다.
2. 가능한 경우 관련 테스트를 실행한다.
3. 테스트 실패 시 원인을 수정한 뒤 다시 테스트한다.
4. `main` 또는 `master` 브랜치에는 직접 commit/push하지 않는다.
5. 작업 내용에 맞는 별도 브랜치를 생성한다.
   - 기능 추가: `feature/<작업명>`
   - 버그 수정: `fix/<작업명>`
   - 리팩토링: `refactor/<작업명>`
   - 문서 수정: `docs/<작업명>`

예:
- `feature/question-search`
- `fix/search-pagination`
- `refactor/question-service`

## Commit 규칙

커밋 메시지는 Conventional Commits 형식을 사용한다.

예:
- `feat: add question search`
- `fix: reset pagination when searching`
- `refactor: simplify question service`
- `test: add question controller tests`
- `docs: update README`

한 작업에 서로 다른 성격의 변경이 포함된 경우 가능한 한 커밋을 분리한다.

불필요한 파일, IDE 설정, 빌드 결과물, 비밀키, 환경변수 파일은 commit하지 않는다.

특히 다음 파일은 내용을 확인한 뒤 commit한다.

- `.env`
- `application.properties`
- `application.yml`
- API key 또는 credential이 포함될 수 있는 설정 파일

비밀정보가 포함되어 있으면 절대 push하지 않는다.

## Push 규칙

작업과 테스트가 정상적으로 끝나면 현재 작업 브랜치를 GitHub의 `origin`으로 push한다.

예:

```bash
git push -u origin feature/question-search
```

push 전에는 반드시 다음을 확인한다.

```bash
git status
git diff
```

이미 commit한 경우 필요하면 다음도 확인한다.

```bash
git log -1
```

## Pull Request

GitHub CLI(`gh`)를 사용할 수 있으면 push 후 Pull Request를 생성한다.

PR의 base 브랜치는 기본적으로 `main`으로 한다.

예:

```bash
gh pr create
```

PR 제목은 변경 내용을 짧게 나타낸다.

예:

```text
fix: reset pagination when searching questions
```

PR 본문에는 다음 내용을 포함한다.

### 변경 내용
- 무엇을 변경했는지

### 변경 이유
- 왜 변경했는지

### 테스트
- 어떤 테스트를 실행했는지
- 수동으로 확인한 내용이 있다면 함께 기록

예:

```text
## 변경 내용
- 질문 검색 시 페이지 번호를 0으로 초기화하도록 수정

## 변경 이유
- 다른 페이지에서 검색할 경우 검색 결과의 첫 페이지가 표시되지 않는 문제 해결

## 테스트
- 검색 후 첫 페이지로 이동하는 것 확인
- 검색어를 유지한 상태에서 페이지 이동 확인
```

## 작업 종료 조건

다음 조건이 충족되어야 작업이 완료된 것으로 본다.

- 요구사항 구현 완료
- 불필요한 변경 없음
- 테스트 실행 완료 또는 테스트를 실행하지 못한 이유 명시
- 변경사항 commit 완료
- 작업 브랜치 GitHub push 완료
- 가능하면 Pull Request 생성 완료

단, `main` 또는 `master` 브랜치 merge는 자동으로 수행하지 않는다.

최종 merge 여부는 사용자가 결정한다.

## 금지 사항

Codex는 다음 행동을 하지 않는다.

- `main` / `master`에 직접 push
- 사용자의 명시적인 요청 없이 force push
- `git push --force`
- 기존 commit history 임의 변경
- 비밀키나 API key commit
- 테스트 실패 상태에서 성공했다고 보고
- 사용자가 작성한 unrelated 변경사항을 임의로 삭제
- 사용자의 확인 없이 Pull Request merge

## 작업 완료 보고

작업 완료 시 아래 내용을 짧게 보고한다.

- 생성한 브랜치
- 주요 변경사항
- 실행한 테스트와 결과
- commit hash와 commit message
- push 여부
- 생성한 Pull Request URL