package app.studybuddy.document;

import java.time.OffsetDateTime;

/** 명세 3.3 DocumentResponse */
public record DocumentResponse(long id, String title, String originalFilename, String mediaType, long sizeBytes,
                               String contentHash, String status, String failureCode, Integer pageCount,
                               Integer chunkCount, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
