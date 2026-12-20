package app.studybuddy.document;

import java.util.ArrayList;
import java.util.List;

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

    public DocumentIngestor(DocumentRepository documents, ChunkRepository chunks, EmbeddingService embeddings,
                            TransactionTemplate tx, TimeSource time, StudyBuddyProperties props) {
        this.documents = documents;
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.tx = tx;
        this.time = time;
        this.props = props;
    }

    @Async("ingestExecutor")
    public void processAsync(long documentId, MediaKind kind, byte[] bytes) {
        process(documentId, kind, bytes);
    }

    public void process(long documentId, MediaKind kind, byte[] bytes) {
        if (!documents.markProcessing(documentId, time.now())) {
            return; // 이미 삭제되었거나 다른 상태
        }
        Integer pageCount = null;
        try {
            ExtractedDocument extracted;
            try {
                extracted = TextExtractor.extract(kind, bytes);
            } catch (ExtractionException e) {
                log.info("자료 {} 텍스트 추출 실패: {}", documentId, e.getMessage());
                documents.markFailed(documentId, FailureCode.TEXT_EXTRACTION_FAILED, null, time.now());
                return;
            }
            pageCount = extracted.pageCount();
            if (!extracted.hasText()) {
                documents.markFailed(documentId, FailureCode.EMPTY_DOCUMENT, pageCount, time.now());
                return;
            }
            Chunker chunker = new Chunker(props.chunk().maxChars(), props.chunk().overlapChars(),
                    embeddings.maxTokens(), embeddings::countPassageTokens);
            List<ChunkDraft> drafts;
            List<float[]> vectors = new ArrayList<>();
            try {
                drafts = chunker.chunk(extracted.units());
                if (drafts.isEmpty()) {
                    documents.markFailed(documentId, FailureCode.EMPTY_DOCUMENT, pageCount, time.now());
                    return;
                }
                for (int from = 0; from < drafts.size(); from += EMBED_BATCH) {
                    List<String> texts = drafts.subList(from, Math.min(drafts.size(), from + EMBED_BATCH)).stream()
                            .map(ChunkDraft::content).toList();
                    vectors.addAll(embeddings.embedPassages(texts));
                    documents.touch(documentId, time.now());
                }
            } catch (RuntimeException e) {
                log.warn("자료 {} 임베딩 실패", documentId, e);
                documents.markFailed(documentId, FailureCode.EMBEDDING_FAILED, pageCount, time.now());
                return;
            }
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
        } catch (RuntimeException e) {
            // 자료가 처리 중 삭제된 경우(FK 위반) 등. 청크는 트랜잭션 롤백으로 남지 않는다.
            log.warn("자료 {} 처리 실패", documentId, e);
            documents.markFailed(documentId, FailureCode.EMBEDDING_FAILED, pageCount, time.now());
        }
    }
}
