package app.studybuddy.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import app.studybuddy.support.IntegrationTestBase;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** MCP 도구를 서비스 계층과 함께 직접 부른다 (stdio 전송은 McpStdioIntegrationTest 에서 확인). */
@ActiveProfiles("mcp")
@TestPropertySource(properties = {
        "spring.main.web-application-type=servlet",
        "spring.ai.mcp.server.enabled=false"
})
class McpToolsIntegrationTest extends IntegrationTestBase {

    static final Path ROOT;

    static {
        try {
            ROOT = Files.createTempDirectory("sb-mcp-root");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void root(DynamicPropertyRegistry r) {
        r.add("study-buddy.mcp.allowed-root", ROOT::toString);
    }

    @Autowired
    StudyBuddyMcpTools tools;

    private JsonNode body(CallToolResult r) {
        return json.readTree(((TextContent) r.content().get(0)).text());
    }

    @Test
    void ac73_addDocumentWaitsForReady_duplicateAndBadPaths() throws Exception {
        Path file = ROOT.resolve("os-" + System.nanoTime() + ".md");
        Files.writeString(file, QuizDoc.TEXT);
        CallToolResult ok = tools.addDocument(file.toString(), null);
        assertThat(ok.isError()).isFalse();
        assertThat(body(ok).get("status").asString()).isEqualTo("READY");

        CallToolResult dup = tools.addDocument(file.toString(), null);
        assertThat(dup.isError()).isTrue();
        assertThat(body(dup).get("code").asString()).isEqualTo("DUPLICATE_DOCUMENT");
        assertThat(body(dup).get("detail").asString()).isNotBlank();

        assertThat(body(tools.addDocument("os.md", null)).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(body(tools.addDocument(ROOT.toString(), null)).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        Path outside = Files.createTempFile("sb-outside", ".md");
        try {
            Files.writeString(outside, "# 밖\n허용 폴더 밖의 파일이다.");
            CallToolResult out = tools.addDocument(outside.toString(), null);
            assertThat(out.isError()).isTrue();
            assertThat(body(out).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void ac54_ac74_quizHidesAnswers_submitMatchesRest() throws Exception {
        Path file = ROOT.resolve("quiz-" + System.nanoTime() + ".md");
        Files.writeString(file, QuizDoc.TEXT);
        long docId = body(tools.addDocument(file.toString(), "퀴즈 자료")).get("id").asLong();

        CallToolResult quiz = tools.createQuiz(List.of(docId), List.of("MULTIPLE_CHOICE"), "NORMAL", 1, null);
        assertThat(quiz.isError()).as(((TextContent) quiz.content().get(0)).text()).isFalse();
        String text = ((TextContent) quiz.content().get(0)).text();
        assertThat(text).doesNotContain("correctIndex").doesNotContain("acceptedAnswers").doesNotContain("modelAnswer")
                .doesNotContain("explanation").doesNotContain("citations");
        long qid = body(quiz).get("questions").get(0).get("id").asLong();
        int correct = json.readTree(jdbc.queryForObject("SELECT answer::text FROM question WHERE id = ?", String.class, qid))
                .get("correctIndex").asInt();

        JsonNode wrong = body(tools.submitAnswer(qid, Map.of("selectedIndex", (correct + 1) % 4)));
        assertThat(wrong.get("correct").asBoolean()).isFalse();
        assertThat(wrong.get("gradedBy").asString()).isEqualTo("RULE");
        assertThat(wrong.get("review").get("box").asInt()).isEqualTo(1);
        assertThat(wrong.get("review").get("dueDate").asString()).isEqualTo("2026-12-21");
        JsonNode right = body(tools.submitAnswer(qid, Map.of("selectedIndex", correct)));
        assertThat(right.get("correct").asBoolean()).isTrue();
        assertThat(right.get("score").asInt()).isEqualTo(1);

        CallToolResult invalid = tools.submitAnswer(qid, Map.of("text", "1"));
        assertThat(invalid.isError()).isTrue();
        assertThat(body(invalid).get("code").asString()).isEqualTo("INVALID_ANSWER");

        clock.setSeoulDate("2026-12-21");
        assertThat(body(tools.listDueReviews(null)).get("items")).hasSize(1);
    }

    @Test
    void otherToolsUseRestShapes() throws Exception {
        Path file = ROOT.resolve("s-" + System.nanoTime() + ".md");
        Files.writeString(file, QuizDoc.TEXT);
        long docId = body(tools.addDocument(file.toString(), null)).get("id").asLong();
        assertThat(body(tools.listDocuments("READY")).get("totalElements").asLong()).isEqualTo(1);
        assertThat(body(tools.listDocuments("NOPE")).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(body(tools.searchChunks("주제1 개념은 프로세스1", null, 3)).get("items").size()).isGreaterThanOrEqualTo(1);
        assertThat(body(tools.listTemplates(null)).get("items")).isEmpty();
        JsonNode summary = body(tools.createSummary(List.of(docId), "ONE_PAGE", null));
        assertThat(summary.get("markdown").asString()).contains("[^1]");
        JsonNode cheat = body(tools.createCheatsheet(List.of(docId), null));
        assertThat(cheat.get("markdown").asString()).contains("## 정의");
        assertThat(body(tools.createSummary(List.of(docId), "HALF", null)).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(body(tools.createQuiz(List.of(docId), List.of("SHORT_ANSWER"), "NORMAL", 21, null)).get("code").asString())
                .isEqualTo("VALIDATION_FAILED");
    }

    static final class QuizDoc {
        static final String TEXT = """
                # 주제 1
                주제1 개념은 프로세스1 자원을 나눠 쓰는 방법이다. 덧붙임 문장.

                # 주제 2
                주제2 개념은 프로세스2 자원을 나눠 쓰는 방법이다. 덧붙임 문장.
                """;
    }
}
