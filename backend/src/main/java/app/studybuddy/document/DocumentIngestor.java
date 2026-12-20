package app.studybuddy.document;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.studybuddy.common.LogSafe;
import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.embedding.EmbeddingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 백그라운드 처리 (R4~R7): PROCESSING → 추출 → 청크 → 임베딩 → (한 트랜잭션) 청크 저장 + READY.
 * 실패하면 청크를 하나도 남기지 않고 FAILED.
 * <p>
 * 처리할 자료는 {@link IngestTracker} 에 등록되어 있고, 끝나면(성공·실패·취소) 등록을 푼다.
 * 취소 표시가 있으면(자료 삭제·종료) DB 에 아무것도 쓰지 않고 멈춘다. 추출·청크·임베딩 루프 안에서도
 * 취소와 처리 시간 한도(study-buddy.ingest.timeout)를 확인한다.
 * 한도(페이지·글자·청크 수)를 넘으면 FAILED DOCUMENT_TOO_LARGE, 시간을 넘으면 FAILED PROCESSING_TIMEOUT.
 * 로그에는 자료 id·개수·예외 종류만 남기고 청크 본문은 남기지 않는다(R44, 전체 예외는 DEBUG).
 */
@Component
public class DocumentIngestor {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestor.class);
    private static final int EMBED_BATCH = 32;

    private final DocumentRepository documents;
    private final ChunkRepository chunks;
    private final EmbeddingService embeddings;
    private final TransactionTemplate tx;
    private final TimeSource time;
    private final StudyBuddyProperties props;
    private final IngestTracker tracker;

    public DocumentIngestor(DocumentRepository documents, ChunkRepository chunks, EmbeddingService embeddings,
                            TransactionTemplate tx, TimeSource time, StudyBuddyProperties props,
                            IngestTracker tracker) {
        this.documents = documents;
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.tx = tx;
        this.time = time;
        this.props = props;
        this.tracker = tracker;
    }

    @Async("ingestExecutor")
    public void processAsync(long documentId, MediaKind kind, byte[] bytes) {
        process(documentId, kind, bytes);
    }

    public void process(long documentId, MediaKind kind, byte[] bytes) {
        try {
            doProcess(documentId, kind, bytes);
        } catch (Cancelled c) {
            log.debug("자료 {} 처리 취소", documentId);
        } finally {
            tracker.unregister(documentId);
        }
    }

    private static final class Cancelled extends RuntimeException {
        Cancelled() {
            super(null, null, false, false);
        }
    }

    private static final class TimedOut extends RuntimeException {
        TimedOut() {
            super(null, null, false, false);
        }
    }

    private void checkCancelled(long documentId) {
        if (tracker.isCancelled(documentId)) {
            throw new Cancelled();
        }
    }

    /** 처리 시간 한도. 임베딩 모델을 처음 읽는(내려받는) 시간은 뺀다. */
    private static final class Deadline {
        private long deadlineNanos;

        Deadline(Duration timeout) {
            this.deadlineNanos = System.nanoTime() + timeout.toNanos();
        }

        void extend(long nanos) {
            deadlineNanos += nanos;
        }

        void check() {
            if (System.nanoTime() - deadlineNanos > 0) {
                throw new TimedOut();
            }
        }
    }

    /** 취소(삭제)된 자료에는 쓰지 않는다. */
    private void fail(long documentId, FailureCode code, Integer pageCount) {
        checkCancelled(documentId);
        documents.markFailed(documentId, code, pageCount, time.now());
    }

    private void doProcess(long documentId, MediaKind kind, byte[] bytes) {
        checkCancelled(documentId);
        if (!documents.markProcessing(documentId, time.now())) {
            return; // 이미 삭제되었거나 다른 상태
        }
        StudyBuddyProperties.Ingest limits = props.ingest();
        Deadline deadline = new Deadline(limits.timeout());
        Runnable checkpoint = () -> {
            checkCancelled(documentId);
            deadline.check();
        };
        Integer pageCount = null;
        try {
            ExtractedDocument extracted;
            try {
                extracted = TextExtractor.extract(kind, bytes, new TextExtractor.Limits(limits.maxPages(),
                        limits.maxChars(), limits.pdfMemoryBytes(), checkpoint));
            } catch (TextExtractor.TooLargeException e) {
                log.info("자료 {} 한도 초과: {}", documentId, e.getMessage());
                fail(documentId, FailureCode.DOCUMENT_TOO_LARGE, null);
                return;
            } catch (ExtractionException e) {
                log.info("자료 {} 텍스트 추출 실패: {}", documentId, e.getMessage());
                fail(documentId, FailureCode.TEXT_EXTRACTION_FAILED, null);
                return;
            }
            checkCancelled(documentId);
            pageCount = extracted.pageCount();
            if (!extracted.hasText()) {
                fail(documentId, FailureCode.EMPTY_DOCUMENT, pageCount);
                return;
            }
            List<ChunkDraft> drafts;
            List<float[]> vectors = new ArrayList<>();
            try {
                long warmStart = System.nanoTime();
                embeddings.warmUp();
                deadline.extend(System.nanoTime() - warmStart);
                Chunker chunker = new Chunker(props.chunk().maxChars(), props.chunk().overlapChars(),
                        embeddings.maxTokens(), embeddings::countPassageTokens);
                drafts = chunker.chunk(extracted.units(), checkpoint);
                if (drafts.isEmpty()) {
                    fail(documentId, FailureCode.EMPTY_DOCUMENT, pageCount);
                    return;
                }
                if (drafts.size() > limits.maxChunks()) {
                    log.info("자료 {} 한도 초과: 청크 {}개 (최대 {})", documentId, drafts.size(), limits.maxChunks());
                    fail(documentId, FailureCode.DOCUMENT_TOO_LARGE, pageCount);
                    return;
                }
                for (int from = 0; from < drafts.size(); from += EMBED_BATCH) {
                    checkpoint.run();
                    List<String> texts = drafts.subList(from, Math.min(drafts.size(), from + EMBED_BATCH)).stream()
                            .map(ChunkDraft::content).toList();
                    vectors.addAll(embeddings.embedPassages(texts));
                    documents.touch(documentId, time.now());
                }
            } catch (Cancelled | TimedOut c) {
                throw c;
            } catch (RuntimeException e) {
                log.warn("자료 {} 임베딩 실패: {}", documentId, LogSafe.describe(e));
                log.debug("자료 {} 임베딩 실패 상세", documentId, e);
                fail(documentId, FailureCode.EMBEDDING_FAILED, pageCount);
                return;
            }
            checkCancelled(documentId);
            final Integer pages = pageCount;
            boolean ready = Boolean.TRUE.equals(tx.execute(status -> {
                chunks.insertAll(documentId, drafts, vectors, time.now());
                if (!documents.markReady(documentId, pages, drafts.size(), time.now())) {
                    status.setRollbackOnly();
                    return false;
                }
                return true;
            }));
            log.info("자료 {} 처리 완료: ready={}, chunks={}", documentId, ready, drafts.size());
        } catch (Cancelled c) {
            throw c;
        } catch (TimedOut t) {
            log.info("자료 {} 처리 시간 한도({}) 초과", documentId, limits.timeout());
            fail(documentId, FailureCode.PROCESSING_TIMEOUT, pageCount);
        } catch (RuntimeException e) {
            // 자료가 처리 중 삭제된 경우(FK 위반) 등. 청크는 트랜잭션 롤백으로 남지 않는다.
            // 예외 메시지에는 배치 INSERT 값(청크 본문·임베딩)이 들어갈 수 있어 종류·SQLState 만 남긴다.
            log.warn("자료 {} 처리 실패: {}", documentId, LogSafe.describe(e));
            log.debug("자료 {} 처리 실패 상세", documentId, e);
            fail(documentId, FailureCode.EMBEDDING_FAILED, pageCount);
        }
    }
}
