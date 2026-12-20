package app.studybuddy.support;

import app.studybuddy.document.ChunkRow;

public final class Chunks {

    private Chunks() {
    }

    public static ChunkRow chunk(long id, String content) {
        return chunk(id, content, null, null);
    }

    public static ChunkRow chunk(long id, String content, Integer page, String headingPath) {
        return new ChunkRow(id, 12, "운영체제 3장", (int) id, page, headingPath, content,
                content.codePointCount(0, content.length()), 0, "본문", null);
    }
}
