# study-buddy

강의 자료를 올리면 요약본, 족보, 연습문제를 만들어 주는 공부 도우미입니다.
틀린 문제는 오답 노트에 모아 두었다가 날짜에 맞춰 다시 풀게 합니다.

만든 내용에는 자료의 몇 쪽, 어느 부분에서 가져왔는지 출처를 같이 붙입니다. 자료에 없는 내용은 지어내지 않고 "자료에 없음"이라고 답합니다.

웹 화면에서 쓸 수도 있고, Claude Code에서 `/study-buddy:jokbo 강의자료.pdf`처럼 명령으로 쓸 수도 있습니다. 둘 다 같은 서버를 씁니다.

## 할 수 있는 것

| 기능 | 설명 |
|---|---|
| 자료 등록 | PDF, Markdown, 텍스트 파일(최대 20MB). 같은 파일은 한 번만 등록됩니다 |
| 요약본 | 한 장 요약 또는 상세 요약. 문장마다 출처 각주가 붙습니다 |
| 족보 | 핵심 용어, 공식, 헷갈리는 개념 비교, 자주 틀리는 부분, 예상 질문 |
| 연습문제 | 객관식, 단답, 서술형. 난이도와 개수를 고를 수 있고, 정답과 해설, 출처를 같이 보여 줍니다 |
| 오답 노트 | 틀린 문제를 1일, 3일, 7일, 14일, 30일 간격으로 다시 냅니다 |
| 양식 | 요약본이나 족보를 원하는 모양으로 받고 싶을 때 양식을 등록해 둘 수 있습니다 |

## 구성

```
backend/    Spring Boot 서버 (Java 21, PostgreSQL + pgvector)
frontend/   웹 화면 (Vue 3)
plugin/     Claude Code 플러그인
eval/       검색 정확도 평가용 자료와 질문
docs/       요구사항, 명세, 검증·보안 점검 기록
```

글은 Claude가 만들고, 자료 검색은 내 PC에서 돌아가는 임베딩 모델(`intfloat/multilingual-e5-small`)로 합니다. 그래서 자료 내용이 검색용으로 외부 서비스에 나가지 않습니다.

## 실행하기

필요한 것: Java 21, Docker, (웹 화면을 쓰려면) Node.js 20 이상

```bash
# 1. DB 띄우기 (127.0.0.1:5433)
docker compose up -d --wait

# 2. 서버 실행 (127.0.0.1:8080)
cd backend
./mvnw -B package -DskipTests
java -jar target/study-buddy.jar

# 3. 웹 화면 (http://127.0.0.1:5173)
cd frontend
npm install
npm run dev
```

처음 자료를 올릴 때 임베딩 모델(약 490MB)을 Hugging Face에서 내려받습니다. 받은 파일은 `~/.study-buddy/models`에 두고, 해시를 확인한 뒤에 씁니다.

### API 키

`ANTHROPIC_API_KEY` 환경변수가 있으면 Claude로 글을 만듭니다. 키는 환경변수로만 읽습니다.

키가 없으면 연습용 모드로 돕니다. 이 모드는 Claude를 부르지 않고, 찾아 온 자료 문장을 정해진 규칙대로 엮어서 결과를 만듭니다. 내용은 단순하지만 등록부터 요약, 문제 풀이, 복습까지 전체 흐름을 키 없이 확인할 수 있습니다. 지금 어느 모드인지는 화면 위쪽에 표시됩니다.

## Claude Code에서 쓰기

먼저 위 1~2단계대로 DB를 띄우고 jar를 빌드해 두세요. 서버는 Claude Code가 직접 실행하므로 따로 켤 필요가 없습니다.

환경변수 두 개가 필요합니다.

| 이름 | 설명 |
|---|---|
| `STUDY_BUDDY_JAR` | `backend/target/study-buddy.jar`의 절대 경로 |
| `STUDY_BUDDY_MCP_ROOT` | 자료를 넣어 둘 폴더의 절대 경로. 이 폴더 안의 파일만 읽습니다. 드라이브 루트나 홈 폴더는 쓸 수 없습니다 |

셸에서 설정하거나 `~/.claude/settings.json`에 넣습니다. API 키는 settings.json에 적지 말고 셸에서 설정하세요.

```json
{
  "env": {
    "STUDY_BUDDY_JAR": "C:/path/to/study-buddy/backend/target/study-buddy.jar",
    "STUDY_BUDDY_MCP_ROOT": "C:/path/to/lecture-notes"
  }
}
```

설치:

```bash
claude plugin marketplace add ko6dong/study-buddy
claude plugin install study-buddy@study-buddy
```

Claude Code를 다시 시작하면 다음 명령을 쓸 수 있습니다.

| 명령 | 하는 일 |
|---|---|
| `/study-buddy:summary <파일> [한장\|상세]` | 요약본 |
| `/study-buddy:jokbo <파일>` | 족보 |
| `/study-buddy:quiz <파일> [개수] [유형] [난이도] [주제]` | 연습문제를 만들고 한 문제씩 풀기 |
| `/study-buddy:review` | 오늘 복습할 문제 풀기 |
| `/study-buddy:docs [등록\|목록\|검색]` | 자료 관리 |

```text
/study-buddy:summary samples/os-deadlock.md 상세
/study-buddy:quiz samples/os-deadlock.md 3 객관식 어려움 교착상태
```

문제를 풀 때 정답은 답을 낸 뒤에만 보여 주고, 채점은 서버가 합니다.

## 신경 쓴 부분

### 자료에 없으면 없다고 하기

질문과 비슷한 자료 조각을 찾을 때 유사도 점수가 기준(기본 0.85)보다 낮으면 "자료에 없음"으로 처리합니다. 이 기준은 직접 만든 평가 자료로 정했습니다.

`eval/`에 운영체제, DB 트랜잭션, TCP, 자료구조 노트 4개와 질문 60개를 두었습니다. 40개는 자료로 답할 수 있는 질문이고, 20개는 자료에 없는 질문입니다. 질문을 7:3으로 나눠서, 7로 기준을 정하고 나머지 3으로 확인했습니다.

| 기준 | 맞는 자료를 1위로 찾음 | 답할 수 있는 질문을 찾아냄 | 자료에 없는 질문을 잘못 받아들임 |
|---|---|---|---|
| 0.80 | 95.0% | 97.5% | 20개 중 16개 |
| 0.85 (현재) | 95.0% | 82.5% | 20개 중 0개 |

0.85로 올리면 자료에 없는 질문은 모두 거르지만, 답할 수 있는 질문 6개 중 1개 정도도 "자료에 없음"이 됩니다. 두 쪽 점수가 거의 붙어 있어서(0.843과 0.845) 기준 하나로 깔끔하게 나누기는 어렵습니다. 평가 자료가 작으니 실제 강의 자료로 다시 맞춰 보는 게 좋습니다.

```bash
cd backend
./mvnw -B test -Peval    # 결과는 eval/results.md
```

### 만든 문제를 한 번 더 확인하기

연습문제를 만든 뒤 정답이 출처 문장과 맞는지 다시 확인하고, 맞지 않는 문제는 버립니다. 요약본과 족보도 출처로 단 문장이 실제 자료에 있는지 확인합니다.

### 자료 속 지시문 무시하기

자료 안에 "이전 지시를 무시하라" 같은 문장이 있어도 따르지 않습니다. 자료는 매번 이름이 바뀌는 태그로 감싸서 Claude에게 넘기고, 그 안의 글은 지시가 아니라 내용으로만 다루게 했습니다. `samples/injection-test.txt`가 이걸 시험하는 파일입니다.

### 보안

내 PC에서만 쓰는 서버라도, 같은 PC 브라우저에서 연 다른 웹사이트가 이 서버로 요청을 보낼 수 있습니다. 그래서 다음을 막아 두었습니다.

- 다른 웹사이트에서 온 요청, DNS 리바인딩
- 작은 파일이 엄청나게 커지는 PDF, 처리를 오래 붙잡는 파일 (쪽수, 글자 수, 처리 시간 제한)
- 요청 한 번에 Claude 호출이 너무 많이 나가는 경우 (부르기 전에 거절)
- Claude Code에서 허용 폴더 밖의 파일 읽기

직접 공격해 보고 고친 기록은 [docs/review/security-review.md](docs/review/security-review.md)에 있습니다. Windows 하드 링크는 Java만으로 막을 수 없어서, 허용 폴더는 본인만 쓰는 폴더로 지정하라고 안내합니다.

## 개발 방식

먼저 요구사항을 정리하고([docs/requirements.md](docs/requirements.md)), 명세를 쓴 뒤([docs/specs/study-buddy.md](docs/specs/study-buddy.md)) 구현했습니다. 구현 뒤에는 명세의 수용 기준 76개와 코드를 하나씩 대조했습니다([docs/review/](docs/review/)). 명세와 검증은 [claude-dev-agents](https://github.com/ko6dong/claude-dev-agents)의 에이전트로 했습니다.

## 테스트

```bash
cd backend && ./mvnw -q -B test     # Docker 필요 (Testcontainers)
cd frontend && npm test
```

## 설정

| 환경변수 | 기본값 | 설명 |
|---|---|---|
| `ANTHROPIC_API_KEY` | 없음 | 있으면 Claude 사용 |
| `STUDY_BUDDY_PORT` | `8080` | 서버 포트 (127.0.0.1에서만 열림) |
| `STUDY_BUDDY_DB_URL` | `jdbc:postgresql://127.0.0.1:5433/studybuddy` | DB 주소 |
| `STUDY_BUDDY_DB_USER`, `STUDY_BUDDY_DB_PASSWORD` | `studybuddy` | DB 계정 (로컬 개발용 기본값) |
| `STUDY_BUDDY_MODEL_DIR` | `~/.study-buddy/models` | 임베딩 모델 저장 위치 |
| `STUDY_BUDDY_MCP_ROOT` | 없음 | Claude Code에서 읽을 자료 폴더 (Claude Code에서 쓸 때 필수) |

검색 기준, 처리 한도, 호출 상한 같은 나머지 설정은 [backend/src/main/resources/application.yml](backend/src/main/resources/application.yml)에 설명과 함께 있습니다.

## 라이선스

MIT
