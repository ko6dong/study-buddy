package app.studybuddy.document;

/** 저장된 청크 (자료 제목 포함). */
public record ChunkRow(long id, long documentId, String documentTitle, int seq, Integer page, String headingPath,
                       String content, int charCount, int sectionSeq, String sectionTitle, String sectionPath) {
}
