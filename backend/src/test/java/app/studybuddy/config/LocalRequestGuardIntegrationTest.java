package app.studybuddy.config;

import java.nio.charset.StandardCharsets;

import app.studybuddy.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** CSRF·DNS 리바인딩 방어 (LocalRequestGuard). */
class LocalRequestGuardIntegrationTest extends IntegrationTestBase {

    @Autowired
    WebApplicationContext context;
    @Autowired
    LocalRequestGuard guard;

    private MockMultipartFile file() {
        return new MockMultipartFile("file", "csrf.txt", "text/plain",
                "CSRF 시험 문서입니다. 다른 사이트가 올리면 안 됩니다.".getBytes(StandardCharsets.UTF_8));
    }

    private long documentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM document", Long.class);
    }

    @Test
    void crossOriginMultipartPostIsRejected() throws Exception {
        Res r = perform(multipart("/api/documents").file(file()).header("Origin", "https://evil.example"));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("FORBIDDEN_ORIGIN");
        assertThat(r.body().get("detail").asString()).contains("다른 웹사이트");
        assertThat(documentCount()).isZero();

        assertThat(perform(multipart("/api/documents").file(file()).header("Origin", "null")).code())
                .isEqualTo("FORBIDDEN_ORIGIN");
        assertThat(perform(multipart("/api/documents").file(file()).header("Origin", "http://127.0.0.1:9999")).code())
                .isEqualTo("FORBIDDEN_ORIGIN");
        assertThat(documentCount()).isZero();
    }

    @Test
    void stateChangingRequestWithoutClientHeaderIsRejected() throws Exception {
        // 기본 요청 헤더(X-Study-Buddy)를 붙이지 않는 MockMvc: 다른 사이트의 form POST 처럼 Origin 도 없다.
        MockMvc raw = MockMvcBuilders.webAppContextSetup(context).addFilters(guard).build();
        MvcResult r = raw.perform(multipart("/api/documents").file(file()).header("Host", "127.0.0.1:8080"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        assertThat(r.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("\"code\":\"FORBIDDEN_ORIGIN\"").contains("X-Study-Buddy");
        MvcResult del = raw.perform(delete("/api/documents/1").header("Host", "127.0.0.1:8080")).andReturn();
        assertThat(del.getResponse().getStatus()).isEqualTo(403);
        // 읽기 요청은 헤더 없이도 된다.
        assertThat(raw.perform(get("/api/system/status").header("Host", "127.0.0.1:8080")).andReturn()
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(documentCount()).isZero();
    }

    @Test
    void foreignHostIsRejectedEvenForReads() throws Exception {
        Res r = perform(get("/api/documents").header("Host", "attacker.rebind.example:8080"));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("FORBIDDEN_HOST");
        assertThat(r.raw()).doesNotContain("\"items\"");
        assertThat(perform(get("/api/system/status").header("Host", "127.0.0.1:9999")).code()).isEqualTo("FORBIDDEN_HOST");
        assertThat(perform(get("/api/system/status").header("Host", "localhost")).code()).isEqualTo("FORBIDDEN_HOST");
        assertThat(perform(get("/api/system/status").header("Host", "127.0.0.1.evil.example:8080")).code())
                .isEqualTo("FORBIDDEN_HOST");
    }

    @Test
    void localHostsAndViteProxyAreAccepted() throws Exception {
        for (String host : new String[] {"127.0.0.1:8080", "localhost:8080", "[::1]:8080", "LOCALHOST:8080",
                "127.0.0.1:5173", "localhost:5173"}) {
            assertThat(perform(get("/api/system/status").header("Host", host)).status()).as(host).isEqualTo(200);
        }
        // 같은 출처(서버 직접)와 Vite 개발 서버(프록시가 Host 를 그대로 넘김)의 쓰기 요청
        Res own = perform(post("/api/templates").header("Origin", "http://127.0.0.1:8080")
                .contentType("application/json").content("{}"));
        assertThat(own.status()).isEqualTo(400);
        assertThat(own.code()).isEqualTo("VALIDATION_FAILED");
        Res vite = perform(multipart("/api/documents").file(file())
                .header("Host", "127.0.0.1:5173").header("Origin", "http://127.0.0.1:5173"));
        assertThat(vite.status()).isEqualTo(202);
    }

    @Test
    void originNormalization() {
        assertThat(LocalRequestGuard.normalizeOrigin("http://LOCALHOST:5173")).isEqualTo("http://localhost:5173");
        assertThat(LocalRequestGuard.normalizeOrigin("http://127.0.0.1")).isEqualTo("http://127.0.0.1:80");
        assertThat(LocalRequestGuard.normalizeOrigin("null")).isNull();
        assertThat(LocalRequestGuard.normalizeOrigin("file:///C:/x.html")).isNull();
        assertThat(LocalRequestGuard.normalizeOrigin("http://user@127.0.0.1:8080")).isNull();
    }
}
