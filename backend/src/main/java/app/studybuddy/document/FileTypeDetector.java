package app.studybuddy.document;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;

/**
 * 확장자와 내용으로 형식을 판정한다 (R1). 클라이언트가 보낸 Content-Type 은 보지 않는다.
 */
public final class FileTypeDetector {

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};

    private FileTypeDetector() {
    }

    public static MediaKind detect(String filename, byte[] bytes) {
        String ext = extension(filename).orElseThrow(() -> unsupported(filename));
        return switch (ext) {
            case "pdf" -> {
                if (!startsWith(bytes, PDF_MAGIC)) {
                    throw unsupported(filename);
                }
                yield MediaKind.PDF;
            }
            case "md", "markdown" -> {
                requireUtf8(bytes, filename);
                yield MediaKind.MARKDOWN;
            }
            case "txt" -> {
                requireUtf8(bytes, filename);
                yield MediaKind.TEXT;
            }
            default -> throw unsupported(filename);
        };
    }

    public static Optional<String> extension(String filename) {
        if (filename == null) {
            return Optional.empty();
        }
        String name = baseName(filename);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return Optional.empty();
        }
        return Optional.of(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** 경로 구분자가 섞여 와도 마지막 이름만 쓴다. */
    public static String baseName(String filename) {
        String n = filename.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        return slash >= 0 ? n.substring(slash + 1) : n;
    }

    /** 확장자를 뗀 파일명 (기본 제목). */
    public static String stem(String filename) {
        String name = baseName(filename);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** UTF-8 디코딩(BOM 제거). 유효하지 않으면 예외. */
    public static String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        String s = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    private static void requireUtf8(byte[] bytes, String filename) {
        try {
            decodeUtf8(bytes);
        } catch (CharacterCodingException e) {
            throw unsupported(filename);
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static ApiException unsupported(String filename) {
        return new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                "지원하지 않는 파일 형식입니다. PDF(.pdf), Markdown(.md, .markdown), UTF-8 텍스트(.txt)만 올릴 수 있습니다.",
                Map.of("allowedExtensions", java.util.List.of("pdf", "md", "markdown", "txt")));
    }
}
