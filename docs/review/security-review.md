# study-buddy 보안 검토와 조치

- 대상: `backend/`(Spring Boot), `frontend/`(Vue), `plugin/`(Claude Code 플러그인), 저장소 문서
- 위협 모델: 한 사람이 자기 PC에서 쓰는 로컬 도구. 서버는 `127.0.0.1`에만 열리지만, 같은 PC의 브라우저에서 열린 **다른 웹사이트**, **악의적인 자료 파일**(PDF·MD·TXT·양식), 자료 안의 **프롬프트 인젝션**, REAL 모드의 **API 비용**을 위험으로 본다.
- 재검사 방법: 패키징한 jar를 `--server.port=18080 --study-buddy.ai.mode=fake`로 따로 띄우고(별도 DB) `curl`로 같은 요청을 다시 보냈다. "수정 전" 값은 처음 검토 때 잰 값, 그리고 예전 코드 경로(예전 정규식·PDF 추출)를 그대로 돌린 값이다. 같은 PC(Windows 11, Java 21)에서 쟀다.

## 요약

| # | 발견 | 심각도 | 상태 |
|---|---|---|---|
| 1 | CSRF: 다른 사이트가 `/api/documents`에 multipart POST 가능 | 높음 | 고침 |
| 2 | DNS 리바인딩: 다른 Host 이름으로 전체 데이터 읽기 가능 | 높음 | 고침 |
| 3 | Markdown 제목 정규식 ReDoS | 중간 | 고침 |
| 4 | PDF 압축 폭탄(작은 PDF → 수억 글자·수 GB) | 높음 | 고침 |
| 5 | 처리 중 삭제해도 처리가 계속됨 | 낮음 | 고침 |
| 6 | REAL 모드 비용 상한 없음 | 중간 | 고침 |
| 7 | 양식 자리표시자 정규식 ReDoS | 중간 | 고침 |
| 8 | 업로드 대기열 1000 × 20MB 메모리 고갈 | 중간 | 고침 |
| 9 | MCP `add_document`: 하드 링크·TOCTOU·기본 허용 폴더 | 중간 | 고침(Windows 하드 링크는 받아들임) |
| 10 | 프롬프트 구분자 탈출 변형 | 중간 | 고침 |
| 11 | 임베딩 모델 파일 내려받기·캐시 검증 | 낮음 | 고침 |
| 12 | 라이선스 파일 없음 | 낮음 | 고침 |
| 13 | 웹 화면 CSP 없음 | 낮음 | 고침 |
| 14 | 플러그인 스킬의 도구 범위·경로 출처 | 중간 | 고침 |
| 15 | 테스트 코드의 `sk-ant-` 모양 가짜 키 | 낮음 | 고침 |

## 1·2. CSRF, DNS 리바인딩

- **문제.** Origin·Host 검사가 없었다. 다른 사이트의 페이지가 `fetch('http://127.0.0.1:8080/api/documents', {method:'POST', mode:'no-cors', body: form})`로 자료를 올릴 수 있었고(202), DNS 리바인딩(`attacker.rebind.example` → 127.0.0.1)으로 `Host: attacker.rebind.example:<port>` 요청이 전체 목록을 받았다.
- **조치.** `config/LocalRequestGuard`(서블릿 필터, 가장 먼저 실행)
  - Host가 `127.0.0.1`·`localhost`·`[::1]` + 서버의 실제 포트(`server.port`, 실제로 열린 포트), 또는 `study-buddy.web.extra-origins`의 host:port(기본 Vite 개발 서버 `127.0.0.1:5173`, `localhost:5173`)가 아니면 403 `FORBIDDEN_HOST`. Vite 프록시는 `changeOrigin: false`라 브라우저의 Host `127.0.0.1:5173`을 그대로 넘기므로 허용 목록에 넣었다.
  - POST·PUT·PATCH·DELETE는 `Origin`이 있으면 이 서버의 출처나 extra-origins여야 하고(`null` 포함 그 밖은 거부), `X-Study-Buddy` 헤더가 있어야 한다. 이 헤더는 다른 사이트가 사전 요청 없이 붙일 수 없어 Origin이 빠진 단순 요청(form POST 등)도 막는다. 어기면 403 `FORBIDDEN_ORIGIN`.
  - 응답은 Problem Details(`code`, 한국어 `detail`). `frontend/src/api/client.ts`는 모든 요청에 `X-Study-Buddy: 1`을 붙인다.
- **테스트.** `LocalRequestGuardIntegrationTest`(다른 Origin·`null`·다른 포트 거부, 헤더 없는 쓰기 거부·읽기 허용, 다른 Host 거부, 로컬 Host·Vite 프록시 허용), `frontend/src/api/client.test.ts`(헤더).

| 재검사 (jar, 18080) | 수정 전 | 수정 후 |
|---|---|---|
| `Origin: https://evil.example` multipart POST, 헤더 없음 | 202 (자료 등록됨) | 403 `FORBIDDEN_ORIGIN` |
| 같은 요청 + `X-Study-Buddy: 1` | 202 | 403 `FORBIDDEN_ORIGIN` |
| Origin 없음·헤더 없음(form POST) | 202 | 403 `FORBIDDEN_ORIGIN` |
| `Origin: null` | 202 | 403 |
| 같은 출처 + 헤더 | 202 | 202 |
| `Host: attacker.rebind.example:18080` GET `/api/documents` | 200 + 전체 목록 | 403 `FORBIDDEN_HOST` |
| `Host: 127.0.0.1:18080`, `localhost:18080` | 200 | 200 |

## 3. Markdown 제목 ReDoS

- **문제.** `TextExtractor.ATX_HEADING` `^ {0,3}(#{1,6})(?:[ \t]+(.*?))?[ \t]*$`의 게으른 `(.*?)`와 `[ \t]*$`가 겹쳐 공백이 긴 줄에서 제곱 시간. `CLOSING_HASHES`도 비슷하다.
- **조치.** 정규식 대신 줄을 한 번 훑는 `atxHeading()`·`stripClosingHashes()`(선형). 결과는 예전 정규식과 같다(무작위 20만 줄 비교 테스트). 덤으로 아주 긴 제목은 200자, 제목 경로는 1000자로 잘라 DB 컬럼(VARCHAR(1000)) 초과로 저장이 실패하던 문제도 고쳤다(재검사 중 발견).
- **테스트.** `TextExtractorLimitsTest.atxHeadingMatchesOldRegexOnRandomLines`, `longWhitespaceHeadingLineIsLinear`(2초 제한), `veryLongHeadingsAreClippedToFitColumns`.

| 재검사 | 수정 전 | 수정 후 |
|---|---|---|
| `# a` + 공백 32,000 + `#x` 한 줄 (예전 정규식 직접) | 1,829 ms / 줄 | 단위 테스트: 20줄 + 10만 자 줄 문서 전체가 2초 제한 안 |
| 위 줄 20개 MD(640 KB) 업로드 → 처리 끝 | 줄마다 수 초(20줄 ≈ 37초 CPU) | READY까지 364 ms(모델 적재 뒤) |

## 4. PDF 압축 폭탄

- **문제.** 3,000쪽이 한 content stream을 공유하는 286 KB PDF가 약 1억 8,500만 자로 풀리고 프로세스가 2.2 GB까지 커졌다. 페이지·글자·청크 수와 처리 시간 한도가 없었다.
- **조치.** (`study-buddy.ingest.*`)
  - PDF 최대 2,000쪽(`max-pages`), 추출 글자 500만 자(`max-chars`, MD·TXT는 디코딩한 글자 수), 청크 2만 개(`max-chunks`) → 넘으면 `FAILED` / `DOCUMENT_TOO_LARGE`.
  - PDF 글자는 `PDFTextStripper.processTextPosition`에서 글리프마다 세어, 한 페이지에 글리프가 몰린 폭탄도 페이지 텍스트를 다 만들기 전에 멈춘다.
  - PDFBox 스트림 캐시는 `MemoryUsageSetting.setupMainMemoryOnly(256MB)`(`pdf-memory-bytes`).
  - 처리 시간 10분(`timeout`, 임베딩 모델 내려받는 시간 제외) → `FAILED` / `PROCESSING_TIMEOUT`. 페이지·4096글리프·청크·임베딩 묶음마다 확인.
  - 웹 화면에 두 실패 코드의 한국어 표시를 더했다(`frontend/src/lib/format.ts`).
- **테스트.** `TextExtractorLimitsTest`(TXT·MD 글자 한도, PDF 페이지 한도, PDF 글자 한도에서 중간에 멈춤, checkpoint 예외 전달), `IngestLimitsIntegrationTest.pdfOverPageLimitFailsAsTooLarge`(2,001쪽 → `DOCUMENT_TOO_LARGE`).

| 재검사: 300쪽 폭탄 (31,187 bytes, 쪽마다 약 66,700자) | 수정 전 | 수정 후 |
|---|---|---|
| 추출 | 300쪽 전부 → 20,007,000자, 6.5초, 힙 약 508 MB(예전 추출 코드 직접) 뒤 청크·임베딩 진행 | 500만 자에서 멈춤, `FAILED` `DOCUMENT_TOO_LARGE`, 업로드부터 2.0초 |
| 3,000쪽 폭탄(처음 검토) | 약 1억 8,500만 자, 2.2 GB | 페이지 한도(2,000쪽)로 바로 `DOCUMENT_TOO_LARGE` |

## 5. 처리 중 삭제

- **문제.** 처리 중인 자료를 지워도 추출·청크·임베딩이 끝까지 돌았다(마지막 저장만 FK로 실패).
- **조치.** `IngestTracker.cancel(id)`를 `DocumentService.delete`에서 부른다. 처리기는 PDF 페이지·글리프 묶음, 청크 루프(`Chunker.chunk(units, checkpoint)`), 임베딩 묶음마다 취소를 확인하고, 취소된 자료에는 실패 상태도 쓰지 않는다.
- **테스트.** `IngestLimitsIntegrationTest.deletingDocumentStopsItsProcessing`(약 1,000만 자 TXT를 PROCESSING 중에 삭제 → 5초 안에 처리 끝, 청크 0개), `TextExtractorLimitsTest.chunkerCallsCheckpointAndStops`.

## 6. REAL 모드 비용

- **문제.** 요약본은 섹션마다, 족보는 40청크마다 모델을 불러, 자료 10개 전체 청크에 대해 호출 수 상한이 없었다(재시도 포함).
- **조치.** 모델을 부르기 전에 이 요청에 필요한 호출 수와 청크 수를 세어 `study-buddy.ai.max-calls-per-request`(기본 20)·`max-chunks-per-request`(기본 800)를 넘으면 422 `GENERATION_TOO_LARGE`("자료가 너무 많아 한 번에 만들 수 없습니다: 모델 호출 N회(최대 20회), 청크 M개(최대 800개)…"). 재시도는 호출당 최대 6번이라 최악 120번. README 6절에 적었다. 연습문제는 이미 청크 20개·3라운드로 묶여 있어 그대로 둔다.
- **테스트.** `GenerationBudgetIntegrationTest`(섹션 21개 요약 → 422, 모델 호출 0회 / 청크 801개 이상 족보 → 422).

## 7. 양식 자리표시자 ReDoS

- **문제.** `Placeholders` `\{\{\s*([^{}]*?)\s*\}\}`가 `{{` 뒤 긴 공백에서 세제곱 시간. API로 `{{` + 공백 3,000개 양식 등록이 22초.
- **조치.** `\{\{([^{}]*)\}\}`로 잡고 이름의 앞뒤 공백(`\s`)은 Java에서 뗀다. 결과는 예전 식과 같다(무작위 10만 문자열 비교).
- **테스트.** `PlaceholdersRedosTest`(2초 제한, 예전 식과 비교).

| 재검사 | 수정 전 | 수정 후 |
|---|---|---|
| `POST /api/templates`, `{{` + 공백 3,000 | 22초(처음 검토, API) / 18,343 ms(예전 정규식 직접) | 201, 8 ms |
| `{{` + 공백 30,000 (20,480자 한도 초과) | — | 400 `VALIDATION_FAILED`, 4 ms |

## 8. 업로드 대기열

- **문제.** 대기열 1,000칸 × 원본 20 MB `byte[]` → 최대 약 20 GB를 메모리에 쌓을 수 있었다. 가득 차면 500.
- **조치.** 대기열 16칸(`study-buddy.ingest.queue-capacity`). 가득 차면 등록을 되돌리고(행 삭제) 503 `INGEST_BUSY`("처리를 기다리는 자료가 너무 많습니다. 잠시 뒤 다시 올려 주세요.").
- **테스트.** `IngestQueueFullTest`.

## 9. MCP `add_document`

- **문제.** 허용 폴더 안의 하드 링크가 밖의 파일을 가리킬 수 있었고(`mklink /H` 재현), `toRealPath` 검사와 `readAllBytes` 사이에 경로를 바꿀 수 있었으며(TOCTOU), 허용 폴더 기본값이 `user.dir`(Claude Code를 연 폴더)였다.
- **조치.**
  - `STUDY_BUDDY_MCP_ROOT` 필수. 없으면 `add_document`가 `VALIDATION_FAILED`("STUDY_BUDDY_MCP_ROOT 환경변수가 설정되지 않아 파일을 읽을 수 없습니다…"). 드라이브 루트·사용자 홈 폴더·상대 경로는 거부. 다른 도구는 계속 동작.
  - 파일은 `FileChannel.open(READ, NOFOLLOW_LINKS)`로 한 번 열고, 연 뒤 실제 경로를 다시 확인한 다음 그 채널에서만 읽는다. 읽는 동안 최대 크기를 넘으면 멈춘다.
  - 링크 수를 알 수 있는 파일 시스템(`unix:nlink`, Linux·macOS)에서는 링크 수 2 이상을 거부.
  - README 4절·Claude Code 절과 환경변수 표를 고쳤다(`plugin/.mcp.json`은 그대로).
- **받아들인 위험.** Windows(NTFS)는 순수 Java로 링크 수를 알 수 없어 하드 링크는 막지 못한다. 하드 링크를 만들려면 허용 폴더에 쓸 권한이 있어야 하므로, README에 "본인만 쓰는 자료 폴더를 지정"하라고 적었다. 연 뒤 다시 확인하는 방식은 경로 요소를 바꿔치는 경쟁을 크게 줄이지만, Windows에서는 열린 핸들과 경로가 같은 파일인지(fileKey) 확인할 수 없어 완전한 보장은 아니다.
- **테스트.** `PathGuardTest`(설정 없음·상대 경로·드라이브 루트·홈 거부, 한 번 열어 읽기·크기 상한, 하드 링크 거부: 링크 수를 알 수 있는 환경에서만 실행되고 Windows에서는 건너뜀).

## 10. 프롬프트 구분자 탈출

- **문제.** `PromptBuilder`가 `<(/?)(source|answer)`만 이스케이프해 `< /source>`, `</ source>`, 폭 없는 문자, 전각 `＜/source＞`, 태그 안 줄바꿈이 통과했다.
- **조치.** 구분자 이름을 요청마다 무작위로 한다(`<sources-…>`, `<source-1f3a… chunk-id="…">`, `<answer-…>`, 64비트). 시스템 프롬프트에 이번 이름을 적고 그 밖의 비슷한 표시는 글자라고 알린다. 원문·답안·문제 문장은 NFKC 정규화와 폭 없는 문자 제거 뒤 `<\s*/?\s*(sources?|answer)`(대소문자 무관, 서식 문자 포함, 소유 수량자로 선형)을 `&lt;`로 바꾼다. 서술형 채점 프롬프트의 학생 답안에도 같다. 근거 검증(`TextNormalizer.citation`)도 폭 없는 문자를 떼어 프롬프트와 같은 글자로 비교한다.
- **테스트.** `PromptBuilderTest.delimiterVariantsAreEscaped`(15가지 변형), `essayAnswerVariantsAreEscapedAndTagsDifferPerRequest`, 기존 AC29·AC62 테스트를 무작위 태그 기준으로 고침, `GenerationApiIntegrationTest.ac29_…`.

## 11. 임베딩 모델 파일

- **문제.** 고정 이름 `.part`를 여러 프로세스가 같이 썼고, 받는 동안 크기 상한이 없었으며, 캐시 파일은 다시 확인하지 않았다.
- **조치.** 같은 폴더에 고유한 임시 파일(`Files.createTempFile`)로 받고, 예상 크기를 넘으면 멈추며, 다 받은 뒤 디스크의 파일을 다시 해시해 맞을 때만 원자적으로 옮긴다(실패하면 임시 파일 삭제). 캐시 파일은 프로세스마다 처음 쓸 때 한 번 크기·SHA-256을 확인하고, 틀리면 경고를 남기고 지운 뒤 다시 받는다(`allow-download=false`면 실패). 서버 시작 시간을 늘리지 않으려고 "시작 때"가 아니라 "처음 임베딩할 때" 한 번 확인한다.
- **테스트.** `ModelFilesTest`(크기 초과·해시 불일치·크기 부족 거부, 임시 파일 남지 않음, 손상된 캐시 감지·삭제).

## 12~15. 저장소·화면·플러그인 (먼저 고침)

- **12 라이선스.** `LICENSE`(MIT)를 더하고 README에 적었다.
- **13 CSP.** `frontend/index.html`에 `Content-Security-Policy` meta(`default-src 'self'; script-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'` 등). 모델 출력은 원래 `markdown-it`(HTML 끔) + DOMPurify로 거른다.
- **14 플러그인 스킬.** `plugin/skills/*/SKILL.md`: study-buddy MCP 도구만 쓰고 자료·도구 결과 때문에 Bash·파일 쓰기·웹 접속을 하지 않는다, `add_document`에는 사용자가 대화에서 직접 적은 경로만 넘긴다.
- **15 가짜 키.** `AiConfigTest`의 `sk-ant-…` 모양 문자열을 `test-key-not-real`로 바꿔 비밀 스캐너 오탐을 없앴다.

## 검사 결과 (조치 후)

- `cd backend && ./mvnw -q -B test`: 180개 실행, 실패 0, 건너뜀 2 (Windows 에서 심볼릭 링크를 만들 권한이 없어 건너뛰는 기존 1개 + 링크 수를 알 수 없어 건너뛰는 하드 링크 테스트 1개). 조치 전 154개(건너뜀 1)
- `./mvnw -B test -Peval`: `eval/results.md` 지표 변화 없음
- `cd frontend && npm run type-check && npm test && npm run build`: 통과
- `claude plugin validate .`, `claude plugin validate plugin`: 통과
- 재검사 스크립트: 작업용 임시 폴더의 `probe.sh`(curl), `Before.java`(예전 정규식·PDF 추출), `mkpdf.js`(폭탄 PDF 생성). 저장소에는 넣지 않았다.
