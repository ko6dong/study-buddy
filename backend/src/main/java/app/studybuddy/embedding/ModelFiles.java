package app.studybuddy.embedding;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 임베딩 모델 파일 (Hugging Face intfloat/multilingual-e5-small, 고정 리비전).
 * 캐시에 없을 때만 한 번 내려받고 SHA-256 을 확인한다. 이후에는 네트워크를 쓰지 않는다 (R7).
 */
public final class ModelFiles {

    private static final Logger log = LoggerFactory.getLogger(ModelFiles.class);

    public static final String MODEL_ID = "intfloat/multilingual-e5-small";
    public static final String REVISION = "614241f622f53c4eeff9890bdc4f31cfecc418b3";
    private static final String BASE = "https://huggingface.co/" + MODEL_ID + "/resolve/" + REVISION + "/onnx/";

    record RemoteFile(String name, String sha256, long size) {
    }

    static final RemoteFile MODEL = new RemoteFile("model.onnx",
            "ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665", 470_268_510L);
    static final RemoteFile TOKENIZER = new RemoteFile("tokenizer.json",
            "0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39", 17_082_730L);

    private final Path dir;

    public ModelFiles(Path cacheRoot) {
        this.dir = cacheRoot.resolve("intfloat__multilingual-e5-small").resolve(REVISION);
    }

    public Path modelPath() {
        return dir.resolve(MODEL.name());
    }

    public Path tokenizerPath() {
        return dir.resolve(TOKENIZER.name());
    }

    public boolean present() {
        return Files.isRegularFile(modelPath()) && Files.isRegularFile(tokenizerPath());
    }

    public void ensure(boolean allowDownload) throws IOException {
        if (present()) {
            return;
        }
        if (!allowDownload) {
            throw new IOException("임베딩 모델 파일이 캐시에 없습니다: " + dir);
        }
        Files.createDirectories(dir);
        for (RemoteFile f : new RemoteFile[] {TOKENIZER, MODEL}) {
            Path target = dir.resolve(f.name());
            if (!Files.isRegularFile(target)) {
                download(f, target);
            }
        }
    }

    private void download(RemoteFile f, Path target) throws IOException {
        log.info("임베딩 모델 파일 내려받기: {} ({} bytes)", f.name(), f.size());
        Path part = target.resolveSibling(f.name() + ".part");
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(BASE + f.name())).GET().build();
        try {
            HttpResponse<InputStream> res = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) {
                throw new IOException("모델 파일 내려받기 실패: HTTP " + res.statusCode());
            }
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                int r;
                while ((r = in.read(buf)) > 0) {
                    sha.update(buf, 0, r);
                    out.write(buf, 0, r);
                }
            }
            String actual = HexFormat.of().formatHex(sha.digest());
            if (!actual.equals(f.sha256())) {
                Files.deleteIfExists(part);
                throw new IOException("모델 파일 해시가 맞지 않습니다: " + f.name());
            }
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("모델 파일 내려받기 중단", e);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
