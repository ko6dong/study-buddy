package app.studybuddy.document;

/** 지원 형식 (R1). */
public enum MediaKind {
    PDF("application/pdf"),
    MARKDOWN("text/markdown"),
    TEXT("text/plain");

    private final String mediaType;

    MediaKind(String mediaType) {
        this.mediaType = mediaType;
    }

    public String mediaType() {
        return mediaType;
    }

    public static MediaKind fromMediaType(String mediaType) {
        for (MediaKind k : values()) {
            if (k.mediaType.equals(mediaType)) {
                return k;
            }
        }
        throw new IllegalArgumentException("unknown media type");
    }
}
