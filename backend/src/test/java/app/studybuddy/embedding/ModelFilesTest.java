package app.studybuddy.embedding;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 보안 검토: 모델 파일 내려받기(고유 임시 파일·크기 상한·디스크 해시)와 캐시 재검증. */
class ModelFilesTest {

    @TempDir
    Path tmp;

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    private long partFiles() throws IOException {
        try (var s = Files.list(tmp)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".part")).count();
        }
    }

    @Test
    void installVerifiesSizeAndHashAndLeavesNoTempFile() throws Exception {
        byte[] data = "model bytes".getBytes(StandardCharsets.UTF_8);
        ModelFiles.RemoteFile f = new ModelFiles.RemoteFile("m.bin", sha(data), data.length);
        Path target = tmp.resolve("m.bin");

        ModelFiles.install(new ByteArrayInputStream(data), f, target);
        assertThat(Files.readAllBytes(target)).isEqualTo(data);

        byte[] bigger = "model bytes plus more".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ModelFiles.install(new ByteArrayInputStream(bigger), f, tmp.resolve("x.bin")))
                .isInstanceOf(IOException.class).hasMessageContaining("예상 크기");
        byte[] tampered = "model bytez".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ModelFiles.install(new ByteArrayInputStream(tampered), f, tmp.resolve("y.bin")))
                .isInstanceOf(IOException.class).hasMessageContaining("해시");
        assertThatThrownBy(() -> ModelFiles.install(new ByteArrayInputStream(new byte[3]), f, tmp.resolve("z.bin")))
                .isInstanceOf(IOException.class).hasMessageContaining("크기");
        assertThat(tmp.resolve("x.bin")).doesNotExist();
        assertThat(tmp.resolve("y.bin")).doesNotExist();
        assertThat(partFiles()).isZero();
    }

    @Test
    void corruptedCacheIsDetectedAndRemoved() throws Exception {
        ModelFiles files = new ModelFiles(tmp);
        Files.createDirectories(files.tokenizerPath().getParent());
        Files.writeString(files.tokenizerPath(), "{\"tampered\": true}");
        Files.writeString(files.modelPath(), "not a model");
        assertThat(files.present()).isTrue();
        assertThatThrownBy(() -> files.ensure(false)).isInstanceOf(IOException.class)
                .hasMessageContaining("해시가 맞지 않습니다");
        assertThat(files.tokenizerPath()).doesNotExist();
    }
}
