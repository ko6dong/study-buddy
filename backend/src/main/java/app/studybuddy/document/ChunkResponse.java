package app.studybuddy.document;

/** 명세 3.3 청크 항목 */
public record ChunkResponse(long id, long documentId, int seq, Integer page, String headingPath, String content,
                            int charCount) {

    public static ChunkResponse of(ChunkRow r) {
        return new ChunkResponse(r.id(), r.documentId(), r.seq(), r.page(), r.headingPath(), r.content(), r.charCount());
    }
}
