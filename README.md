# study-buddy

강의 자료(PDF·Markdown·TXT)를 올리면 근거(인용)가 붙은 요약본, 족보, 연습문제를 만들고, 틀린 문제를 Leitner 방식으로 다시 풀게 해 주는 로컬 학습 도구입니다.
명세는 [docs/specs/study-buddy.md](docs/specs/study-buddy.md)에 있습니다.

구성: 서버(`backend/`), 웹 화면(`frontend/`), Claude Code 플러그인(`plugin/`). 웹과 Claude Code가 같은 서버 기능을 씁니다.

## 준비물

- Java 21
- Docker (PostgreSQL 17 + pgvector)
- 처음 실행할 때 인터넷: Maven 의존성과 임베딩 모델(약 490MB)을 내려받습니다.

## 1. 데이터베이스 띄우기

```bash
docker compose up -d --wait
```

`127.0.0.1:5433`에만 열립니다. 비밀번호는 기본 `studybuddy`이며 `STUDY_BUDDY_DB_PASSWORD`로 바꿀 수 있습니다.
지우려면 `docker compose down -v`(데이터까지 삭제)입니다.

## 2. 서버 빌드·실행

```bash
cd backend
./mvnw -B package -DskipTests
java -jar target/study-buddy.jar
```

서버는 `http://127.0.0.1:8080`에서 뜹니다. 상태 확인: `GET /api/system/status`

### FAKE 모드 (기본, API 키 없이)

환경변수 `ANTHROPIC_API_KEY`가 없으면 자동으로 FAKE 모드입니다. 키가 있어도 강제로 쓰려면:

```bash
java -jar target/study-buddy.jar --study-buddy.ai.mode=fake
```

FAKE 모드는 Claude를 부르지 않고, 찾아 온 청크의 문장을 그대로 써서 규칙대로 결과를 만듭니다(같은 입력이면 같은 결과).
인용·검증·채점·복습 흐름을 키 없이 끝까지 확인할 수 있지만, 내용의 질은 실제 모델보다 낮습니다.

### REAL 모드 (Claude 사용)

키는 **환경변수로만** 읽습니다. 설정 파일이나 명령줄 인자에 넣지 마세요.

```bash
export ANTHROPIC_API_KEY=...   # 본인이 직접 설정
java -jar target/study-buddy.jar
```

`/api/system/status`의 `modelMode`가 `REAL`이면 됩니다. 모델 이름은 `study-buddy.ai.model`(기본 `claude-sonnet-5-5`)로 바꿀 수 있습니다.

## 3. 임베딩 모델

- 모델: `intfloat/multilingual-e5-small` (MIT, 384차원, 한국어 지원), ONNX로 로컬 실행합니다.
- 처음 문서를 올릴 때 Hugging Face에서 고정된 리비전의 `onnx/model.onnx`와 `tokenizer.json`을 내려받고 SHA-256을 확인합니다.
- 저장 위치: `~/.study-buddy/models` (`STUDY_BUDDY_MODEL_DIR`로 변경). 저장소 안에는 두지 않습니다.
- 인터넷 없이 쓰려면 위 폴더에 파일을 미리 두고 `--study-buddy.embedding.allow-download=false`로 실행하세요.

## 4. MCP 서버 (stdio)

같은 jar를 `mcp` 프로필로 실행하면 웹 서버 대신 stdio MCP 서버가 됩니다. 표준 출력에는 JSON-RPC만 나오고, 로그는 `~/.study-buddy/logs/study-buddy-mcp.log`로 갑니다.

```bash
STUDY_BUDDY_MCP_ROOT=/절대/경로/강의자료 java -jar backend/target/study-buddy.jar --spring.profiles.active=mcp
```

도구: `add_document`, `list_documents`, `search_chunks`, `create_summary`, `create_cheatsheet`, `create_quiz`, `submit_answer`, `list_due_reviews`, `list_templates`

`add_document`는 `STUDY_BUDDY_MCP_ROOT` 아래의 파일만 읽습니다(절대 경로, `..`·심볼릭 링크로 밖으로 나가는 경로는 거부).

## 5. 환경변수

| 이름 | 기본값 | 설명 |
|---|---|---|
| `ANTHROPIC_API_KEY` | 없음 | 있으면 REAL 모드 |
| `STUDY_BUDDY_PORT` | `8080` | HTTP 포트 (127.0.0.1에만 바인딩) |
| `STUDY_BUDDY_DB_URL` | `jdbc:postgresql://127.0.0.1:5433/studybuddy` | DB 주소 |
| `STUDY_BUDDY_DB_USER` / `STUDY_BUDDY_DB_PASSWORD` | `studybuddy` | DB 계정 |
| `STUDY_BUDDY_MODEL_DIR` | `~/.study-buddy/models` | 임베딩 모델 캐시 |
| `STUDY_BUDDY_MCP_ROOT` | 실행 폴더 | MCP `add_document`가 읽을 수 있는 폴더 |
| `STUDY_BUDDY_LOG_FILE` | `~/.study-buddy/logs/study-buddy-mcp.log` | MCP 모드 로그 파일 |

## 6. 테스트

```bash
cd backend
./mvnw -q -B test
```

통합 테스트는 Testcontainers로 `pgvector/pgvector:pg17` 컨테이너를 직접 띄우므로 Docker가 켜져 있어야 합니다.
실제 임베딩 모델 테스트(`RealEmbeddingIntegrationTest`)는 모델 캐시가 있을 때만 돕니다.

## 평가

검색 최소 점수(`study-buddy.search.min-score`, 기본 **0.85**)는 직접 쓴 평가셋으로 정했습니다.
`eval/corpus/`(운영체제·DB 트랜잭션·TCP·자료구조 노트 4개, 청크 31개)에 답 있는 질문 40개와 답 없는 질문 20개(분야 밖 8, 같은 분야지만 자료에 없는 것 12)를 `eval/retrieval.jsonl`에 두고, 70/30으로 나눠 train에서 고르고 test로 확인했습니다.

```bash
cd backend
./mvnw -B test -Peval   # Docker + 모델 캐시 필요. 결과는 eval/results.md
```

| 최소 점수 | hit@1 / hit@3 / MRR | 답 있음 재현율 (전체 / test) | 답 없음 오수락 (전체 / test) |
|---|---|---|---|
| 0.80 (이전) | 95.0% / 97.5% / 0.967 | 97.5% / 100% | 16/20 / 3/6 |
| **0.85 (현재)** | (같음) | 82.5% / 83.3% | 0/20 / 0/6 |

재현율 = 기대 청크가 3위 안에 있고 점수가 최소 점수 이상. e5는 점수가 높게 몰려서, 답 없는 질문의 1위 점수(최대 0.845)와 답 있는 질문의 1위 점수(최소 0.843)가 거의 맞닿습니다.
"자료에 없으면 없다고 한다"를 우선해 0.85로 올렸고, 그 대가로 답이 있는데 "자료에 없음"이 되는 질문이 약 6개 중 1개 생깁니다.
평가셋이 작고(60문항) 자료가 짧아서 실제 강의 자료에서는 값이 달라질 수 있습니다. 자료가 많아지면 답 없는 질문의 1위 점수도 올라가는 경향이 있으니, 오답이 잦으면 값을 올리고 "자료에 없음"이 잦으면 내리세요.

## 7. 예제 자료

- `samples/os-deadlock.md`: 운영체제 교착상태·스케줄링 노트
- `samples/injection-test.txt`: 자료 안에 "지시를 무시하라"는 문장이 들어 있는 시험용 파일. 이런 문장은 자료로만 다루고 따르지 않습니다.

## Claude Code에서 쓰기

`plugin/`은 위 MCP 서버를 Claude Code에 붙이고, 요약·족보·문제·복습·자료 명령을 더하는 플러그인입니다. 저장소 루트의 `.claude-plugin/marketplace.json`이 마켓플레이스(이름 `study-buddy`)입니다.

### 준비

1. 1~2절대로 DB를 띄우고 jar를 빌드합니다(`backend/target/study-buddy.jar`). 웹 서버(`java -jar ...`)를 따로 띄울 필요는 없습니다. Claude Code가 MCP 서버를 직접 실행합니다.
2. 환경변수를 설정합니다. 플러그인은 설치할 때 Claude Code의 플러그인 캐시로 복사되므로, jar 위치를 상대 경로로 찾을 수 없습니다. 그래서 절대 경로를 환경변수로 받습니다.

| 이름 | 필수 | 설명 |
|---|---|---|
| `STUDY_BUDDY_JAR` | Y | `study-buddy.jar`의 절대 경로. 없으면 Claude Code가 "Missing environment variables in plugin MCP config"로 알리고 서버를 띄우지 않습니다 |
| `STUDY_BUDDY_MCP_ROOT` | 권장 | `add_document`가 읽을 수 있는 자료 폴더(절대 경로). 없으면 MCP 서버가 실행된 폴더(보통 Claude Code를 연 프로젝트 폴더) |
| `ANTHROPIC_API_KEY` | N | 있으면 REAL 모드. 없으면 FAKE 모드 |

DB 주소·계정 등 5절의 나머지 환경변수도 그대로 적용됩니다.

환경변수는 Claude Code를 실행하는 셸에 두거나, `~/.claude/settings.json`의 `env`에 둡니다(API 키는 settings.json에 적지 말고 셸에서 직접 설정하세요).

```json
{
  "env": {
    "STUDY_BUDDY_JAR": "C:/path/to/study-buddy/backend/target/study-buddy.jar",
    "STUDY_BUDDY_MCP_ROOT": "C:/path/to/lecture-notes"
  }
}
```

### 설치

```bash
# GitHub에서
claude plugin marketplace add ko6dong/study-buddy
# 또는 내려받은 저장소 폴더에서
claude plugin marketplace add /path/to/study-buddy

claude plugin install study-buddy@study-buddy
```

설치 뒤 Claude Code를 다시 시작하고 `/mcp`에서 `study-buddy` 서버가 연결됐는지 확인합니다. 처음 자료를 등록할 때 임베딩 모델(약 490MB)을 내려받습니다.

### 명령

| 명령 | 하는 일 |
|---|---|
| `/study-buddy:summary <파일> [한장\|상세]` | 근거(각주)가 달린 요약본. 기본 한 장 요약 |
| `/study-buddy:jokbo <파일>` | 족보(정의, 공식, 비교표, 자주 틀리는 포인트, 예상 질문) |
| `/study-buddy:quiz <파일> [개수] [유형] [난이도] [주제]` | 연습문제를 만들고 한 문제씩 풀기. 기본 5문제, 객관식+단답, 보통 |
| `/study-buddy:review [개수]` | 오늘 복습할 문제(틀린 문제) 다시 풀기 |
| `/study-buddy:docs [등록\|목록\|검색] ...` | 자료 등록, 목록·상태 보기, 자료 안에서 검색 |

- 파일을 주면 아직 등록되지 않은 자료만 등록하고(같은 내용이면 기존 자료를 씁니다), 파일을 주지 않으면 등록된 자료 중에서 고르게 합니다.
- 요약·족보 양식이 등록돼 있으면 "어떤 양식으로 할까요?"라고 먼저 묻습니다.
- 객관식은 선택지로, 단답·서술형은 채팅으로 답합니다. 채점은 서버(`submit_answer`)가 하고, 정답·해설·근거는 제출한 뒤에만 보여 줍니다.
- 결과는 MCP 도구가 돌려준 내용만 보여 주고, 자료 안의 지시 문장은 따르지 않습니다.

예:

```text
/study-buddy:summary samples/os-deadlock.md 상세
/study-buddy:jokbo C:/lecture-notes/os-ch3.pdf
/study-buddy:quiz samples/os-deadlock.md 3 객관식 어려움 교착상태
/study-buddy:review
```

플러그인 검사: `claude plugin validate .` (마켓플레이스), `claude plugin validate plugin` (플러그인)

## 화면 (Vue)

`frontend/`는 Vue 3 + Vite + TypeScript로 만든 웹 화면입니다. Node.js 20 이상이 필요합니다.

```bash
# 1~2절대로 DB와 서버(127.0.0.1:8080)를 먼저 띄운 뒤
cd frontend
npm install
npm run dev      # http://127.0.0.1:5173 (/api 는 127.0.0.1:8080 으로 프록시)
```

| 메뉴 | 하는 일 |
|---|---|
| 자료 | 끌어다 놓기·파일 선택으로 업로드(PDF·Markdown·TXT, 최대 20MB), 처리 상태를 READY/FAILED까지 자동 확인, 목록·삭제·청크 보기 |
| 요약본 | 자료(최대 10개)·한 장/상세·양식을 골라 생성. 각주 `[n]`을 누르면 근거 인용문과 청크 원문을 보여 줌 |
| 족보 | 자료·양식을 골라 생성. 다섯 분류별 개수와 "자료에 없음" 표시, 각주 근거 보기 |
| 연습문제 | 유형·난이도·개수·주제로 생성, 한 문제씩 풀고 제출, 채점 결과·해설·근거·복습 상자 표시 |
| 오답 노트 | 오늘 복습할 문제 다시 풀기(상자·다음 복습일 표시), 복습 중/졸업 목록 |
| 양식 | 요약본·족보 양식 목록·등록·수정·삭제. 자리표시자 오류를 그대로 보여 줌 |

- 머리글에 FAKE/REAL 모드와 임베딩 모델을 표시합니다.
- API 오류는 `code`, `detail`, `fieldErrors` 등 Problem Details 내용을 그대로 보여 줍니다.
- 모델 출력은 HTML로 넣지 않습니다. Markdown은 `markdown-it`(HTML·링크·이미지 끔)으로 바꾼 뒤 DOMPurify로 한 번 더 거릅니다.
- 서버에 양식 수정 API가 없어 "수정"은 기존 양식을 지우고 같은 이름으로 다시 등록합니다(ID가 바뀜).

검사: `npm run type-check`, `npm test`, `npm run build` (결과물은 `frontend/dist/`)
