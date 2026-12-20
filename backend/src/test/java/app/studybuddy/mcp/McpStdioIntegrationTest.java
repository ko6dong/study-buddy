package app.studybuddy.mcp;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;

import app.studybuddy.StudyBuddyApplication;
import app.studybuddy.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * AC72·R43: 애플리케이션을 {@code mcp} 프로파일로 <b>별도 프로세스</b>로 띄워 stdio 로 MCP 를 주고받는다.
 * initialize → notifications/initialized → tools/list → tools/call(list_documents) 를 보내고,
 * 3.12 의 도구 9개가 있는지, 그리고 그동안 stdout 의 모든 줄이 JSON-RPC 2.0 메시지인지 확인한다.
 * <p>
 * 자식 프로세스는 테스트와 같은 클래스패스(테스트 클래스 제외)로 실행하고, DB 는 통합 테스트의 Testcontainers 를 쓴다.
 * 임베딩은 해시(모델 내려받기 없음), 모델은 FAKE 다.
 */
class McpStdioIntegrationTest {

    static final List<String> EXPECTED_TOOLS = List.of("add_document", "list_documents", "search_chunks",
            "list_templates", "create_summary", "create_cheatsheet", "create_quiz", "submit_answer",
            "list_due_reviews");
    static final long TIMEOUT_SECONDS = 90;

    final ObjectMapper json = JsonMapper.builder().build();
    final List<String> stdoutLines = Collections.synchronizedList(new ArrayList<>());
    final BlockingQueue<String> stdout = new LinkedBlockingQueue<>();
    final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    Process process;

    @TempDir
    Path tmp;

    @AfterEach
    void stop() throws InterruptedException {
        if (process != null && process.isAlive()) {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
        // Windows 는 프로세스가 끝난 뒤에도 잠시 로그 파일 핸들을 놓지 않아 @TempDir 정리가 실패할 수 있다.
        Path log = tmp.resolve("mcp.log");
        for (int i = 0; i < 50; i++) {
            try {
                java.nio.file.Files.deleteIfExists(log);
                return;
            } catch (java.io.IOException e) {
                Thread.sleep(100);
            }
        }
    }

    @Test
    void ac72_stdioServerListsNineToolsAndStdoutCarriesOnlyJsonRpc() throws Exception {
        PostgreSQLContainer db = IntegrationTestBase.database();
        Path root = Files.createDirectories(tmp.resolve("root"));
        List<String> cmd = new ArrayList<>(List.of(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-cp", applicationClasspathJar().toString(),
                StudyBuddyApplication.class.getName(),
                "--spring.profiles.active=mcp",
                "--spring.datasource.url=" + db.getJdbcUrl(),
                "--spring.datasource.username=" + db.getUsername(),
                "--spring.datasource.password=" + db.getPassword(),
                "--study-buddy.ai.mode=fake",
                "--study-buddy.embedding.provider=hash",
                "--study-buddy.mcp.allowed-root=" + root,
                "--logging.file.name=" + tmp.resolve("mcp.log")));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().remove("ANTHROPIC_API_KEY");
        process = pb.start();
        pump(process.getInputStream(), true);
        pump(process.getErrorStream(), false);
        OutputStream in = process.getOutputStream();

        send(in, """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
                 "capabilities":{},"clientInfo":{"name":"study-buddy-test","version":"1.0"}}}""");
        JsonNode init = awaitResponse(1);
        assertThat(init.path("result").path("serverInfo").path("name").asString()).isEqualTo("study-buddy");
        assertThat(init.path("result").path("capabilities").has("tools")).isTrue();

        send(in, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        send(in, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
        JsonNode list = awaitResponse(2);
        List<String> names = new ArrayList<>();
        list.path("result").path("tools").forEach(t -> names.add(t.path("name").asString()));
        assertThat(names).containsExactlyInAnyOrderElementsOf(EXPECTED_TOOLS);

        // DB 를 쓰는 도구 호출도 한 번 (실행 중 로그가 stdout 으로 새지 않는지)
        send(in, """
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_documents","arguments":{}}}""");
        JsonNode call = awaitResponse(3);
        assertThat(call.path("result").path("isError").asBoolean()).isFalse();

        in.close(); // stdin 이 닫히면 서버도 끝난다
        process.waitFor(15, TimeUnit.SECONDS);
        Thread.sleep(200); // 남은 출력 수집

        assertThat(stdoutLines).as("stdout").isNotEmpty();
        for (String line : List.copyOf(stdoutLines)) {
            JsonNode msg;
            try {
                msg = json.readTree(line);
            } catch (RuntimeException e) {
                fail("stdout 에 JSON-RPC 가 아닌 줄: " + line);
                return;
            }
            assertThat(msg.isObject()).as(line).isTrue();
            assertThat(msg.path("jsonrpc").asString()).as(line).isEqualTo("2.0");
        }
    }

    void send(OutputStream in, String message) throws IOException {
        String oneLine = message.replace("\r", "").replace("\n", "");
        in.write((oneLine + "\n").getBytes(StandardCharsets.UTF_8));
        in.flush();
    }

    JsonNode awaitResponse(int id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            String line = stdout.poll(500, TimeUnit.MILLISECONDS);
            if (line == null) {
                if (!process.isAlive()) {
                    fail("MCP 서버가 끝났습니다 (exit " + process.exitValue() + "). stderr:\n" + stderr());
                }
                continue;
            }
            JsonNode msg;
            try {
                msg = json.readTree(line);
            } catch (RuntimeException e) {
                continue; // 마지막에 모든 줄을 다시 검사해 실패시킨다
            }
            if (msg.path("id").asInt(-1) == id) {
                return msg;
            }
        }
        fail("응답 " + id + " 을 " + TIMEOUT_SECONDS + "초 안에 받지 못했습니다. stdout=" + stdoutLines + "\nstderr:\n" + stderr());
        return null;
    }

    void pump(InputStream stream, boolean isStdout) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (isStdout) {
                        stdoutLines.add(line);
                        stdout.add(line);
                    } else {
                        synchronized (stderr) {
                            stderr.writeBytes((line + "\n").getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (IOException ignored) {
                // 프로세스 종료
            }
        }, isStdout ? "mcp-stdout" : "mcp-stderr");
        t.setDaemon(true);
        t.start();
    }

    String stderr() {
        synchronized (stderr) {
            String s = stderr.toString(StandardCharsets.UTF_8);
            return s.length() > 4000 ? s.substring(s.length() - 4000) : s;
        }
    }

    /**
     * 테스트 클래스패스에서 테스트 클래스(target/test-classes)를 뺀 클래스패스를 manifest 전용 jar 로 만든다.
     * (Surefire 는 Windows 명령줄 길이 때문에 클래스패스를 manifest jar 로 넘기므로 그 안의 Class-Path 도 펼친다.)
     */
    Path applicationClasspathJar() throws IOException {
        List<Path> entries = new ArrayList<>();
        for (String e : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (e.isBlank()) {
                continue;
            }
            Path p = Paths.get(e).toAbsolutePath();
            entries.add(p);
            if (p.toString().endsWith(".jar") && Files.isRegularFile(p)) {
                try (JarFile jar = new JarFile(p.toFile())) {
                    Manifest mf = jar.getManifest();
                    String cp = mf == null ? null : mf.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
                    if (cp != null) {
                        for (String u : cp.trim().split("\\s+")) {
                            entries.add(Paths.get(p.getParent().toUri().resolve(URI.create(u))));
                        }
                    }
                }
            }
        }
        String classPath = entries.stream()
                .filter(p -> !p.toString().contains("surefire"))
                .filter(p -> !p.endsWith("test-classes"))
                .filter(p -> Files.exists(p))
                .map(p -> p.toUri().toString())
                .distinct()
                .collect(Collectors.joining(" "));
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
        Path jar = tmp.resolve("classpath.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            // manifest 만
        }
        return jar;
    }
}
