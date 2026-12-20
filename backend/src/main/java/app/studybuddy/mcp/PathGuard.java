package app.studybuddy.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;

/**
 * MCP add_document 경로 검사 (R43, Q10 결정).
 * <ol>
 *   <li>절대 경로여야 한다.</li>
 *   <li>정규화(., .. 제거)한 경로가 허용 폴더 아래여야 한다.</li>
 *   <li>심볼릭 링크를 따라간 실제 경로도 허용 폴더 아래여야 한다 (링크 탈출 거부).</li>
 *   <li>존재하는 일반 파일이어야 한다.</li>
 * </ol>
 * 어기면 VALIDATION_FAILED.
 */
public final class PathGuard {

    private final Path root;
    private final Path rootReal;

    public PathGuard(Path allowedRoot) {
        try {
            this.root = allowedRoot.toAbsolutePath().normalize();
            this.rootReal = root.toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("study-buddy.mcp.allowed-root 폴더가 없습니다: " + allowedRoot, e);
        }
        if (!Files.isDirectory(rootReal)) {
            throw new IllegalStateException("study-buddy.mcp.allowed-root 는 폴더여야 합니다: " + allowedRoot);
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
            throw reject("허용 폴더(study-buddy.mcp.allowed-root) 밖의 파일은 읽을 수 없습니다.");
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

    private static ApiException reject(String reason) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "path 값이 올바르지 않습니다: " + reason,
                Map.of("fieldErrors", List.of(Map.of("field", "path", "reason", reason))));
    }
}
