package app.studybuddy.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.FieldErrors;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;

import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 자료 등록·조회·삭제 (R1~R4, R8). */
@Service
public class DocumentService {

    private final DocumentRepository documents;
    private final ChunkRepository chunks;
    private final DocumentIngestor ingestor;
    private final TransactionTemplate tx;
    private final TimeSource time;
    private final IngestTracker tracker;
    private final long maxBytes;

    public DocumentService(DocumentRepository documents, ChunkRepository chunks, DocumentIngestor ingestor,
                           IngestTracker tracker, TransactionTemplate tx, TimeSource time, StudyBuddyProperties props) {
        this.documents = documents;
        this.chunks = chunks;
        this.ingestor = ingestor;
        this.tracker = tracker;
        this.tx = tx;
        this.time = time;
        this.maxBytes = props.upload().maxBytes();
    }

    public long maxBytes() {
        return maxBytes;
    }

    /** 크기 검사만 먼저 (MCP 가 파일을 다 읽기 전에 쓰기 위함). */
    public void checkSize(long size) {
        if (size <= 0) {
            throw new ApiException(ErrorCode.EMPTY_FILE, "빈 파일(0바이트)은 올릴 수 없습니다.", Map.of("actualBytes", 0));
        }
        if (size > maxBytes) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE, "파일 크기가 최대 " + maxBytes + "바이트를 넘습니다.",
                    Map.of("maxBytes", maxBytes, "actualBytes", size));
        }
    }

    /** 검사 순서: 제목 → 크기 → 형식 → 중복 (R2). 통과하면 UPLOADED 로 저장하고 처리를 예약한다. */
    public DocumentResponse upload(String originalFilename, String title, byte[] bytes) {
        String filename = originalFilename == null ? "" : FileTypeDetector.baseName(originalFilename).strip();
        String effectiveTitle = title;
        if (effectiveTitle != null) {
            int len = effectiveTitle.strip().codePointCount(0, effectiveTitle.strip().length());
            if (len < 1 || len > 200) {
                throw FieldErrors.single("title", "1~200자여야 합니다.");
            }
            effectiveTitle = effectiveTitle.strip();
        }
        checkSize(bytes.length);
        MediaKind kind = FileTypeDetector.detect(filename, bytes);
        if (effectiveTitle == null) {
            effectiveTitle = truncate(FileTypeDetector.stem(filename), 200);
        }
        String hash = sha256(bytes);
        final String finalTitle = effectiveTitle;
        long id;
        try {
            id = tx.execute(status -> {
                documents.findByHash(hash).ifPresent(existing -> {
                    if (existing.status() != DocumentStatus.FAILED) {
                        throw duplicate(existing.id());
                    }
                    // R3: 같은 해시가 FAILED 면 지우고 새로 등록한다.
                    documents.delete(existing.id());
                });
                return documents.insertUploaded(finalTitle, truncate(filename, 255), kind.mediaType(),
                        bytes.length, hash, time.now());
            });
        } catch (DuplicateKeyException e) {
            // 동시에 같은 파일이 올라온 경우 (R3)
            long existing = documents.findByHash(hash).map(DocumentRow::id).orElse(-1L);
            throw duplicate(existing);
        }
        DocumentResponse response = get(id);
        // 대기열에 있는 동안에도 생존 신호를 보내도록 예약 전에 등록한다 (StaleDocumentSweeper).
        tracker.register(id);
        try {
            ingestor.processAsync(id, kind, bytes);
        } catch (TaskRejectedException e) {
            // 대기열이 가득 참: 등록을 되돌리고(행 삭제) 503 으로 알린다. 원본 바이트는 메모리에만 있었다.
            tracker.unregister(id);
            documents.delete(id);
            throw new ApiException(ErrorCode.INGEST_BUSY,
                    "처리를 기다리는 자료가 너무 많습니다. 잠시 뒤 다시 올려 주세요.", Map.of());
        } catch (RuntimeException e) {
            // 그 밖에 예약하지 못한 경우: 원본이 없으므로 FAILED 로 둔다.
            tracker.unregister(id);
            documents.markFailed(id, FailureCode.TEXT_EXTRACTION_FAILED, null, time.now());
            throw e;
        }
        return response;
    }

    public DocumentResponse get(long id) {
        return toResponse(documents.findById(id)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.DOCUMENT_NOT_FOUND, "자료", id)));
    }

    public PageResponse<DocumentResponse> list(String status, int page, int size) {
        PageResponse.validate(page, size);
        if (status != null) {
            try {
                DocumentStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                throw FieldErrors.single("status", "UPLOADED, PROCESSING, READY, FAILED 중 하나여야 합니다.");
            }
        }
        List<DocumentResponse> items = documents.list(status, page, size).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, page, size, documents.count(status));
    }

    /** 처리 중인 자료면 처리도 멈춘다(취소 표시 → 다음 확인 지점에서 DB 에 쓰지 않고 끝남). */
    public void delete(long id) {
        tracker.cancel(id);
        if (!documents.delete(id)) {
            throw ApiException.notFound(ErrorCode.DOCUMENT_NOT_FOUND, "자료", id);
        }
    }

    public PageResponse<ChunkResponse> chunks(long documentId, int page, int size) {
        PageResponse.validate(page, size);
        get(documentId);
        List<ChunkResponse> items = chunks.listByDocument(documentId, page, size).stream().map(ChunkResponse::of).toList();
        return new PageResponse<>(items, page, size, chunks.countByDocument(documentId));
    }

    public ChunkResponse chunk(long chunkId) {
        return chunks.findById(chunkId).map(ChunkResponse::of)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.CHUNK_NOT_FOUND, "청크", chunkId));
    }

    private DocumentResponse toResponse(DocumentRow r) {
        return new DocumentResponse(r.id(), r.title(), r.originalFilename(), r.mediaType(), r.sizeBytes(),
                r.contentHash(), r.status().name(), r.failureCode(), r.pageCount(),
                r.status() == DocumentStatus.READY ? r.chunkCount() : null,
                time.toZone(r.createdAt()), time.toZone(r.updatedAt()));
    }

    private static ApiException duplicate(long existingId) {
        return new ApiException(ErrorCode.DUPLICATE_DOCUMENT, "같은 내용의 자료가 이미 등록되어 있습니다.",
                Map.of("existingDocumentId", existingId));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max));
    }
}
