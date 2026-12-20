## 검증 보고서 후속 조치

- 대상 보고서: `docs/review/verify-study-buddy.md` (기록이므로 고치지 않음)
- 경로 표기: 백엔드 소스는 `backend/src/main/java/app/studybuddy/`, 테스트는 `backend/src/test/java/app/studybuddy/` 아래 상대 경로

| 보고서 항목 | 조치 | 바뀐 파일 | 테스트 |
|---|---|---|---|
| D3 sweeper가 대기 중 자료를 FAILED로 바꿈 (권장 1) | 생존 신호 방식으로 바꿈. 처리를 예약한 프로세스가 대기 중(UPLOADED)·처리 중(PROCESSING) 자료를 `IngestTracker`에 등록하고, `ingest.heartbeat`(1분)마다 `updated_at`을 갱신한다(모델 내려받기 중에도 계속). 정리는 기동 직후와 heartbeat마다 돌며 `ingest.stale-after`(3분) 넘게 신호가 끊긴 자료만, 이 프로세스가 맡은 자료는 빼고 FAILED로 바꾼다. 대기열이 가득 차 예약에 실패한 자료는 바로 FAILED | `document/IngestTracker.java`(새), `document/StaleDocumentSweeper.java`, `document/DocumentService.java`, `document/DocumentIngestor.java`, `document/DocumentRepository.java`(`touchAll`, `failStale` 제외 목록), `config/StudyBuddyProperties.java`, `resources/application.yml` | `document/StaleDocumentSweeperIntegrationTest`(6개: 이전 실행 잔여 → FAILED, 다른 프로세스의 최근 신호 유지, 20분 대기 자료 유지, 맡은 자료 건너뜀, 신호 끊긴 뒤 stale-after 경계, 취소된 처리는 아무것도 쓰지 않음) |
| D4 양식 "수정"이 삭제 후 재생성 (권장 2) | `PUT /api/templates/{id}` 추가. 등록과 같은 검사(필드 → 자리표시자 → 이름 중복), ID 유지, kind 변경은 400 `VALIDATION_FAILED`. 화면은 PUT 사용(삭제·재생성·복구 코드 제거). 명세 3.5 갱신 | `template/TemplateController.java`, `TemplateService.java`, `TemplateRepository.java`; `frontend/src/api/client.ts`, `endpoints.ts`, `views/TemplatesView.vue` | `template/TemplateApiIntegrationTest`(2개: ID·기존 결과 templateId 유지, 검사·404·409·kind 변경), `frontend/src/api/client.test.ts`(PUT 1회, 같은 ID) |
| R42 owner_id 조건 누락 (권장 3) | 보고서가 든 쿼리 모두에 owner 조건 추가. question·attempt·quiz_document는 quiz와, generation_document는 generation과, document_chunk는 document와 JOIN 해 owner로 거른다. `lockQuestion`(`FOR UPDATE OF q`)도 같음 | `document/DocumentRepository.java`(touch/markReady/markFailed/failStale), `document/ChunkRepository.java`(countByDocument, embedding), `quiz/QuizRepository.java`(questionsOf, findQuestions, lockQuestion, attempts, countAttempts, 퀴즈 자료 목록), `review/ReviewRepository.java`(update, touch), `generation/GenerationRepository.java`(자료 목록) | 기존 통합 테스트 전체 통과 |
| R12 정규화된 quote로 화면 강조 실패 (권장 4) | 저장 형태는 그대로 두고 명세 3.2를 "정규화한 인용문"으로 고침. 화면은 원문과 quote를 같은 방식(NFKC, 연속 공백 → 하나, 앞뒤 공백 제거)으로 정규화하며 위치표를 만들어 원문 구간을 강조 | `frontend/src/lib/quote.ts`(새), `components/CitationDialog.vue`, 명세 3.2 | `frontend/src/lib/quote.test.ts`(6개: 여러 줄 인용, 정확 일치, 전각 NFKC, 없음·빈 값, 서로게이트 쌍) |
| R19/R20 droppedCount 집계 (권장 5) | 길이 위반 문장·항목은 버리되 droppedCount에 넣지 않음(근거 실패와 R20 비교표 구조 불일치만 셈). 명세 R19·R20에 적음 | `generation/SummaryService.java`, `generation/CheatsheetService.java` | `SummaryServiceTest.r19_lengthViolationsAreDiscardedButNotCountedAsDropped`, `CheatsheetServiceTest.r20_fieldLengthViolationsAreNotCountedAsDropped` |
| R29 판정 순서 (권장 5) | 구현 순서(구조 → 근거 → 중복 → 검증기)를 명세 R28·R29에 적음. 중복 후보에 검증기 호출을 쓰지 않아 더 단순하고 모델 호출이 적다 | `quiz/QuizService.java`(주석), 명세 R28·R29 | 기존 `ac50_sameStemEveryRoundIsDuplicate` |
| R17 가짜 모델 족보 term (권장 9) | 명세를 구현(앞뒤 문장부호를 뗀 2자 이상 첫 어절, 없으면 그 청크 건너뜀)에 맞춤 | 명세 R17 | 기존 `FakeChatGatewayTest` |
| AC72/R43 stdio 자동 테스트 없음 (권장 6) | 애플리케이션을 `mcp` 프로파일로 **별도 JVM**으로 띄워 stdin/stdout으로 `initialize` → `notifications/initialized` → `tools/list` → `tools/call(list_documents)`를 주고받고, 9개 도구와 stdout 모든 줄이 JSON-RPC 2.0인지 확인. 일반 `./mvnw test`에서 돈다(약 20초) | `mcp/McpStdioIntegrationTest.java`(새), `support/IntegrationTestBase.java`(`database()`) | 위 테스트 |
| R44 WARN 로그의 원문 (권장 7) | 처리 실패·예기치 못한 오류는 WARN/ERROR에 자료 id와 예외 종류 체인·SQLState·앱 코드 위치만 남기고, 전체 예외(메시지에 배치 INSERT 값이 들어갈 수 있음)는 DEBUG로만 | `common/LogSafe.java`(새), `document/DocumentIngestor.java`, `common/GlobalExceptionHandler.java`, `mcp/StudyBuddyMcpTools.java` | 전체 테스트 로그에서 청크 본문이 찍히지 않음 확인 |
| 명세 갱신 (권장 9) | 0.80 → 0.85(R9, R24, AC17, AC44, 7장 Q2, 8장 Q2 문구), 3.12 스킬 표에 `docs`와 quiz `[주제]`(및 양식 선택), 4.2에 `section_seq`/`section_title`/`section_path`와 CHECK 제약, 4.1·8장 Q6에 끊긴 처리 정리 방식 | `docs/specs/study-buddy.md` | - |
| X6 검색이 HNSW 인덱스를 못 탐 | 안쪽 쿼리를 `ORDER BY embedding <=> q LIMIT n`으로 바꾸고 자료 조건은 `hnsw.iterative_scan = relaxed_order`(pgvector 1.0.0, `ef_search` 200, 트랜잭션 한정)로, 최소 점수·동점 정렬(chunkId 오름차순)은 바깥 쿼리에서 적용. 후보 수 = max(2k, k+20) | `document/ChunkRepository.java`, 명세 4.2 | `document/SearchIndexIntegrationTest`(EXPLAIN: 새 쿼리는 `Index Scan using ix_chunk_embedding`, 예전 모양은 인덱스 못 씀 / 결과가 정확 검색과 같음 / 인덱스 경로에서도 documentIds·READY 거르기와 개수 유지) |
| 기타: 테스트 간 간섭 | 통합 테스트 `@BeforeEach`가 TRUNCATE 전에 남은 처리를 취소(`IngestTracker.cancelAll`)하고 끝날 때까지(`awaitIdle`, 최대 120초) 기다린다. 처리기는 단계마다 취소 표시를 보고 DB에 쓰지 않고 멈춘다 | `support/IntegrationTestBase.java`, `document/DocumentIngestor.java` | 전체 테스트 로그에 `uq_chunk_document_seq` 충돌 없음, `StaleDocumentSweeperIntegrationTest.cancelledBackgroundWorkWritesNothing` |

### 검색 인덱스 참고

- 테스트 DB(청크 수천 개 이하)에서는 플래너가 전체 비교 + 정렬을 고른다. 그래서 테스트는 `enable_seqscan`·`enable_sort`를 끄고 EXPLAIN을 확인한다(쿼리 모양이 인덱스를 쓸 수 있는지 검사). 같은 테스트를 청크 약 2만 개로 돌려 보면 설정을 바꾸지 않아도 플래너가 `ix_chunk_embedding`을 골랐다.
- HNSW는 근사 검색이다. 384차원 무작위 벡터 2만 개에서는 정확 검색과 상위 8개 중 일부가 달랐다(무작위 고차원 벡터는 HNSW에 가장 불리한 경우). 실제 임베딩은 뭉쳐 있어 재현율이 높지만, 자료가 아주 많아지면 `hnsw.ef_search`(`ChunkRepository.EF_SEARCH`) 조정이 필요할 수 있다.
- 평가(`./mvnw -B test -Peval`) 코퍼스는 청크 31개라 정확 검색 경로를 타며, `eval/results.md`는 바뀌지 않았다.

### 하지 않은 것

- 보고서 권장 8(X3 MCP 목록 100개 제한, X2 추가 오류 코드)과 권장 10(AC32·AC75·AC76·AC16 부분 테스트 보강)은 이번 범위 밖이라 그대로 두었다.
- 처리기가 멈춘(hang) 경우에도 생존 신호는 계속 나간다. 처리 자체의 시간 제한은 이번에 더하지 않았다.
