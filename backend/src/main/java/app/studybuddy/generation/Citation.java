package app.studybuddy.generation;

/** 근거 (명세 3.2). chunkId·quote 외의 값은 서버가 DB 에서 채운 스냅숏이다. */
public record Citation(long chunkId, long documentId, String documentTitle, Integer page, String headingPath,
                       String quote) {
}
