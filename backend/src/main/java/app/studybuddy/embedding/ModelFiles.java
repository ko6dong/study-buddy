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
 * 캐시 파일도 프로세스마다 처음 쓸 때 한 번 해시를 확인한다.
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
    private boolean verified;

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

    /**
     * 캐시 파일을 확인하고, 없거나 해시가 틀리면 내려받는다.
     * 캐시 파일의 SHA-256 은 이 인스턴스(프로세스)에서 처음 부를 때 한 번 확인한다. 틀리면 경고를 남기고 지운 뒤 다시 받는다.
     */
    public synchronized void ensure(boolean allowDownload) throws IOException {
        if (verified) {
            return;
        }
        Files.createDirectories(dir);
        for (RemoteFile f : new RemoteFile[] {TOKENIZER, MODEL}) {
            Path target = dir.resolve(f.name());
            if (Files.isRegularFile(target)) {
                if (Files.size(target) == f.size() && sha256(target).equals(f.sha256())) {
                    continue;
                }
                log.warn("임베딩 모델 캐시 파일이 손상되었거나 바뀌었습니다. 지우고 다시 받습니다: {}", f.name());
                Files.delete(target);
            }
            if (!allowDownload) {
                throw new IOException("임베딩 모델 파일이 캐시에 없거나 해시가 맞지 않습니다: " + target);
            }
            download(f, target);
        }
        verified = true;
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) {
                sha.update(buf, 0, r);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /**
     * 같은 폴더의 고유한 임시 파일로 받는다(여러 프로세스가 동시에 받아도 섞이지 않음). 예상 크기를 넘으면 멈추고,
     * 다 받은 뒤 디스크의 파일을 다시 해시해서 맞을 때만 원자적으로 옮긴다.
     */
    void download(RemoteFile f, Path target) throws IOException {
        log.info("임베딩 모델 파일 내려받기: {} ({} bytes)", f.name(), f.size());
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(BASE + f.name())).GET().build();
        try {
            HttpResponse<InputStream> res = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) {
                res.body().close();
                throw new IOException("모델 파일 내려받기 실패: HTTP " + res.statusCode());
            }
            try (InputStream in = res.body()) {
                install(in, f, target);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("모델 파일 내려받기 중단", e);
        }
    }

    /** 스트림을 임시 파일에 쓰고(크기 상한) 해시를 확인한 뒤 target 으로 옮긴다. */
    static void install(InputStream in, RemoteFile f, Path target) throws IOException {
        Path part = Files.createTempFile(target.getParent(), f.name() + ".", ".part");
        try {
            long total = 0;
            try (OutputStream out = Files.newOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                int r;
                while ((r = in.read(buf)) > 0) {
                    total += r;
                    if (total > f.size()) {
                        throw new IOException("모델 파일이 예상 크기(" + f.size() + " bytes)보다 큽니다: " + f.name());
                    }
                    out.write(buf, 0, r);
                }
            }
            if (total != f.size()) {
                throw new IOException("모델 파일 크기가 맞지 않습니다: " + f.name() + " (" + total + " bytes)");
            }
            if (!sha256(part).equals(f.sha256())) {
                throw new IOException("모델 파일 해시가 맞지 않습니다: " + f.name());
            }
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }
}
