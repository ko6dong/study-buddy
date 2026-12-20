package app.studybuddy.support;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import app.studybuddy.StudyBuddyApplication;
import app.studybuddy.document.IngestTracker;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 통합 테스트 공통: Testcontainers PostgreSQL 17 + pgvector (한 JVM 에서 하나를 공유), FAKE 모델, 해시 임베딩.
 * 실제 임베딩(e5) 검사는 RealEmbeddingIntegrationTest 가 모델 캐시가 있을 때만 한다.
 */
@SpringBootTest(classes = StudyBuddyApplication.class, properties = {
        "server.port=8080",
        // 20MB 짜리 TXT 로 대기·취소를 확인하는 테스트가 있어 글자 수 한도만 넉넉히 둔다 (한도 자체는 따로 확인).
        "study-buddy.ingest.max-chars=25000000",
        "study-buddy.ai.mode=fake",
        "study-buddy.embedding.provider=hash",
        "study-buddy.search.min-score=0.30",
        "logging.level.app.studybuddy=WARN"
})
@AutoConfigureMockMvc
@Import(TestBeans.class)
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    static {
        DB.start();
    }

    /** 같은 컨테이너를 Spring 컨텍스트 밖(예: 자식 프로세스로 띄운 MCP 서버)에서 쓸 때. */
    public static PostgreSQLContainer database() {
        return DB;
    }

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DB::getJdbcUrl);
        r.add("spring.datasource.username", DB::getUsername);
        r.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper json;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected MutableClock clock;
    @Autowired
    protected ScriptedChatGateway model;
    @Autowired
    protected TestBeans.SwitchableShuffler shuffler;

    @Autowired
    protected IngestTracker ingestTracker;

    /**
     * 앞 테스트가 예약한 자료 처리를 취소하고 끝날 때까지 기다린 뒤 비운다.
     * 그러지 않으면 TRUNCATE … RESTART IDENTITY 뒤에 앞 테스트의 처리가 같은 id 의 새 자료에 청크를 쓸 수 있다.
     */
    @BeforeEach
    void resetState() throws InterruptedException {
        ingestTracker.cancelAll();
        if (!ingestTracker.awaitIdle(Duration.ofSeconds(120))) {
            throw new IllegalStateException("앞 테스트의 자료 처리가 끝나지 않았습니다: " + ingestTracker.activeIds());
        }
        jdbc.execute("TRUNCATE document, document_chunk, template, generation, generation_document, quiz, "
                + "quiz_document, question, attempt, review_item RESTART IDENTITY CASCADE");
        clock.set(TestBeans.DEFAULT_NOW);
        model.reset();
        shuffler.reset();
    }

    // ---- HTTP 도우미 ----

    protected record Res(int status, JsonNode body, String raw) {
        public String code() {
            return body.path("code").asString();
        }
    }

    protected Res perform(org.springframework.test.web.servlet.RequestBuilder req) throws Exception {
        MvcResult r = mvc.perform(req).andReturn();
        String raw = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = raw.isEmpty() ? json.nullNode() : json.readTree(raw);
        return new Res(r.getResponse().getStatus(), body, raw);
    }

    protected Res getJson(String url) throws Exception {
        return perform(get(java.net.URI.create(url)));
    }

    protected Res postJson(String url, Object body) throws Exception {
        String content = body instanceof String s ? s : json.writeValueAsString(body);
        return perform(post(url).contentType(MediaType.APPLICATION_JSON).content(content));
    }

    protected Res upload(String filename, byte[] bytes, String title) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, "application/octet-stream", bytes);
        var req = multipart("/api/documents").file(file);
        if (title != null) {
            req.param("title", title);
        }
        return perform(req);
    }

    protected Res upload(String filename, String text) throws Exception {
        return upload(filename, text.getBytes(StandardCharsets.UTF_8), null);
    }

    /** 업로드 후 READY/FAILED 가 될 때까지 기다린다. */
    protected JsonNode waitDone(long id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (true) {
            JsonNode doc = getJson("/api/documents/" + id).body();
            String status = doc.path("status").asString();
            if (status.equals("READY") || status.equals("FAILED") || System.nanoTime() > deadline) {
                return doc;
            }
            Thread.sleep(50);
        }
    }

    protected long uploadReady(String filename, String text) throws Exception {
        Res r = upload(filename, text);
        if (r.status() != 202) {
            throw new IllegalStateException("upload failed: " + r.raw());
        }
        long id = r.body().get("id").asLong();
        JsonNode doc = waitDone(id);
        if (!doc.path("status").asString().equals("READY")) {
            throw new IllegalStateException("not ready: " + doc);
        }
        return id;
    }

    protected static List<Long> ids(long... ids) {
        return java.util.Arrays.stream(ids).boxed().toList();
    }
}
