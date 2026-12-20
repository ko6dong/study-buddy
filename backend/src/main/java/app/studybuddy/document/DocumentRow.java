package app.studybuddy.document;

import java.time.OffsetDateTime;

public record DocumentRow(long id, String title, String originalFilename, String mediaType, long sizeBytes,
                          String contentHash, DocumentStatus status, String failureCode, Integer pageCount,
                          Integer chunkCount, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
