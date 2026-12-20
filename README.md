# study-buddy

강의 자료(PDF·Markdown·TXT)를 올리면 근거(인용)가 붙은 요약본, 족보, 연습문제를 만들고, 틀린 문제를 Leitner 방식으로 다시 풀게 해 주는 로컬 학습 도구입니다.
명세는 [docs/specs/study-buddy.md](docs/specs/study-buddy.md)에 있습니다.

이 저장소에는 지금 서버(`backend/`)만 있습니다. Vue 화면과 Claude Code 플러그인은 아직 없습니다.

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

## 7. 예제 자료

- `samples/os-deadlock.md`: 운영체제 교착상태·스케줄링 노트
- `samples/injection-test.txt`: 자료 안에 "지시를 무시하라"는 문장이 들어 있는 시험용 파일. 이런 문장은 자료로만 다루고 따르지 않습니다.
