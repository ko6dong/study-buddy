package app.studybuddy.mcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;

/**
 * MCP add_document 경로 검사 (R43, Q10 결정).
 * <ol>
 *   <li>허용 폴더(STUDY_BUDDY_MCP_ROOT)가 설정되어 있어야 하고, 드라이브 루트·사용자 홈 폴더는 안 된다.</li>
 *   <li>절대 경로여야 한다.</li>
 *   <li>정규화(., .. 제거)한 경로가 허용 폴더 아래여야 한다.</li>
 *   <li>심볼릭 링크를 따라간 실제 경로도 허용 폴더 아래여야 한다 (링크 탈출 거부).</li>
 *   <li>존재하는 일반 파일이어야 한다.</li>
 *   <li>읽기: 마지막 경로 요소를 링크로 따라가지 않고 한 번 연 뒤, 연 다음에 실제 경로를 다시 확인하고,
 *       그 채널에서만 읽는다(검사와 읽기 사이 바꿔치기 방지). 링크 수를 알 수 있는 파일 시스템(unix:nlink)에서는
 *       링크 수가 2 이상인 파일(하드 링크)을 거부한다. Windows(NTFS)는 순수 Java 로 링크 수를 알 수 없어
 *       하드 링크는 막지 못한다(README 참고).</li>
 * </ol>
 * 어기면 VALIDATION_FAILED.
 */
public final class PathGuard {

    private final Path root;
    private final Path rootReal;

    /**
     * 설정값으로 만든다. 비어 있거나 쓸 수 없는 폴더면 IllegalStateException (메시지는 사용자에게 보여 줄 한국어).
     */
    public static PathGuard of(String configuredRoot) {
        if (configuredRoot == null || configuredRoot.isBlank()) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 환경변수가 설정되지 않아 파일을 읽을 수 없습니다. "
                    + "자료 폴더의 절대 경로로 설정한 뒤 Claude Code 를 다시 시작하세요.");
        }
        Path p;
        try {
            p = Path.of(configuredRoot.strip());
        } catch (InvalidPathException e) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 경로 형식이 올바르지 않습니다.");
        }
        if (!p.isAbsolute()) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 는 절대 경로여야 합니다.");
        }
        return new PathGuard(p);
    }

    public PathGuard(Path allowedRoot) {
        try {
            this.root = allowedRoot.toAbsolutePath().normalize();
            this.rootReal = root.toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 폴더가 없습니다: " + allowedRoot, e);
        }
        if (!Files.isDirectory(rootReal)) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 는 폴더여야 합니다: " + allowedRoot);
        }
        if (rootReal.getParent() == null) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 에 드라이브 루트(" + rootReal
                    + ")는 쓸 수 없습니다. 자료만 모아 둔 폴더를 지정하세요.");
        }
        if (isUserHome(rootReal)) {
            throw new IllegalStateException("STUDY_BUDDY_MCP_ROOT 에 사용자 홈 폴더는 쓸 수 없습니다. "
                    + "자료만 모아 둔 폴더를 지정하세요.");
        }
    }

    private static boolean isUserHome(Path real) {
        String home = System.getProperty("user.home");
        if (home == null || home.isBlank()) {
            return false;
        }
        try {
            return real.equals(Path.of(home).toRealPath());
        } catch (IOException | InvalidPathException e) {
            return false;
        }
    }

    public Path root() {
        return rootReal;
    }

    public Path resolve(String input) {
        if (input == null || input.isBlank()) {
            throw reject("path 는 필수입니다.");
        }
        Path p;
        try {
            p = Path.of(input.strip());
        } catch (InvalidPathException e) {
            throw reject("경로 형식이 올바르지 않습니다.");
        }
        if (!p.isAbsolute()) {
            throw reject("절대 경로여야 합니다.");
        }
        Path normalized = p.normalize();
        if (!normalized.startsWith(root) && !normalized.startsWith(rootReal)) {
            throw reject("허용 폴더(STUDY_BUDDY_MCP_ROOT) 밖의 파일은 읽을 수 없습니다.");
        }
        Path real;
        try {
            real = normalized.toRealPath();
        } catch (NoSuchFileException e) {
            throw reject("파일이 없습니다.");
        } catch (IOException e) {
            throw reject("파일에 접근할 수 없습니다.");
        }
        if (!real.startsWith(rootReal)) {
            throw reject("심볼릭 링크가 허용 폴더 밖을 가리킵니다.");
        }
        if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw reject("일반 파일이어야 합니다 (디렉터리 불가).");
        }
        return real;
    }

    /**
     * {@link #resolve(String)} 한 경로를 한 번 열어 읽는다. 크기는 {@code sizeCheck} 로 먼저 검사하고(넘으면 그 예외),
     * 읽는 동안 maxBytes 를 넘으면 실제 읽은 크기로 다시 sizeCheck 를 부른다.
     */
    public byte[] read(Path real, long maxBytes, LongConsumer sizeCheck) {
        try (FileChannel ch = FileChannel.open(real, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            // 연 뒤에 다시 확인: 검사와 열기 사이에 경로가 링크로 바뀌었으면 거부한다.
            Path again;
            try {
                again = real.toRealPath();
            } catch (IOException e) {
                throw reject("파일에 접근할 수 없습니다.");
            }
            if (!again.equals(real) || !again.startsWith(rootReal)
                    || !Files.isRegularFile(again, LinkOption.NOFOLLOW_LINKS)) {
                throw reject("검사하는 동안 파일 경로가 바뀌었습니다.");
            }
            checkLinkCount(again);
            sizeCheck.accept(ch.size());
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(ch.size(), maxBytes));
            ByteBuffer buf = ByteBuffer.allocate(1 << 16);
            long total = 0;
            while (ch.read(buf) > 0) {
                buf.flip();
                total += buf.remaining();
                if (total > maxBytes) {
                    sizeCheck.accept(total);
                    throw reject("파일이 너무 큽니다.");
                }
                out.write(buf.array(), 0, buf.remaining());
                buf.clear();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw reject("파일을 읽을 수 없습니다.");
        }
    }

    /** 링크 수를 알 수 있으면(unix:nlink) 2 이상인 파일을 거부한다. */
    static void checkLinkCount(Path p) {
        Object n;
        try {
            n = Files.getAttribute(p, "unix:nlink", LinkOption.NOFOLLOW_LINKS);
        } catch (UnsupportedOperationException | IllegalArgumentException | IOException e) {
            return; // Windows 등: 알 수 없음
        }
        if (n instanceof Number num && num.intValue() > 1) {
            throw reject("하드 링크(링크 수 " + num.intValue() + ")인 파일은 읽지 않습니다. 파일을 복사해서 등록하세요.");
        }
    }

    static ApiException reject(String reason) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "path 값이 올바르지 않습니다: " + reason,
                Map.of("fieldErrors", List.of(Map.of("field", "path", "reason", reason))));
    }
}
