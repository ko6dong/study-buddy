package app.studybuddy.document;

/** 저장 전 청크. seq 는 자료 안에서 0부터. */
public record ChunkDraft(int seq, Integer page, String headingPath, String content, int charCount,
                         int sectionSeq, String sectionTitle, String sectionPath) {
}
