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

    private void assertRejected(String path) {
        assertThatThrownBy(() -> guard.resolve(path)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
