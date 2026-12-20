package app.studybuddy.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PathGuardTest {

    @TempDir
    Path tmp;
    Path root;
    Path outside;
    PathGuard guard;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectories(tmp.resolve("root"));
        outside = Files.createDirectories(tmp.resolve("outside"));
        Files.writeString(root.resolve("os.md"), "# 교착상태");
        Files.createDirectories(root.resolve("sub"));
        Files.writeString(outside.resolve("secret.txt"), "비밀");
        guard = new PathGuard(root);
    }

    @Test
    void ac73_absoluteFileUnderRootIsAccepted() throws IOException {
        assertThat(guard.resolve(root.resolve("os.md").toString())).isEqualTo(root.resolve("os.md").toRealPath());
        assertThat(guard.resolve(root.resolve("sub").resolve("..").resolve("os.md").toString()))
                .isEqualTo(root.resolve("os.md").toRealPath());
    }

    @Test
    void ac73_relativeAndDirectoryRejected() {
        assertRejected("os.md");
        assertRejected(root.resolve("sub").toString());
        assertRejected(root.resolve("missing.pdf").toString());
        assertRejected("");
        assertRejected(null);
    }

    @Test
    void q10_outsideRootAndTraversalRejected() {
        assertRejected(outside.resolve("secret.txt").toString());
        assertRejected(root.resolve("..").resolve("outside").resolve("secret.txt").toString());
    }

    @Test
    void q10_symlinkEscapeRejected() throws IOException {
        Path link = root.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, outside.resolve("secret.txt"));
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("이 환경에서는 심볼릭 링크를 만들 수 없습니다: " + e.getMessage());
        }
        assertRejected(link.toString());
    }

    @Test
    void rootMustBeConfiguredAndNotDriveRootOrHome() {
        assertThatThrownBy(() -> PathGuard.of(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STUDY_BUDDY_MCP_ROOT 환경변수가 설정되지 않아");
        assertThatThrownBy(() -> PathGuard.of("  ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PathGuard.of("relative/dir")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("절대 경로");
        Path driveRoot = tmp.toAbsolutePath().getRoot();
        assertThatThrownBy(() -> PathGuard.of(driveRoot.toString())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("드라이브 루트");
        assertThatThrownBy(() -> PathGuard.of(System.getProperty("user.home"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("홈 폴더");
        assertThat(PathGuard.of(root.toString()).root()).isEqualTo(guard.root());
    }

    @Test
    void readOpensOnceAndEnforcesSize() throws IOException {
        Path real = guard.resolve(root.resolve("os.md").toString());
        assertThat(new String(guard.read(real, 1000, size -> {
        }), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("# 교착상태");
        java.util.List<Long> seen = new java.util.ArrayList<>();
        assertThatThrownBy(() -> guard.read(real, 3, size -> {
            seen.add(size);
            if (size > 3) {
                throw new IllegalArgumentException("too large " + size);
            }
        })).isInstanceOf(IllegalArgumentException.class);
        assertThat(seen).isNotEmpty();
    }

    @Test
    void hardLinkRejectedWhereLinkCountIsKnown() throws IOException {
        Path link = root.resolve("hard.txt");
        try {
            Files.createLink(link, outside.resolve("secret.txt"));
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("이 환경에서는 하드 링크를 만들 수 없습니다: " + e.getMessage());
        }
        try {
            Files.getAttribute(link, "unix:nlink");
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            Assumptions.abort("이 파일 시스템은 링크 수를 알려 주지 않습니다 (Windows NTFS: README 에 범위 밖으로 적음)");
        }
        Path real = guard.resolve(link.toString());
        assertThatThrownBy(() -> guard.read(real, 1000, size -> {
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("하드 링크"));
    }

    private void assertRejected(String path) {
        assertThatThrownBy(() -> guard.resolve(path)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
