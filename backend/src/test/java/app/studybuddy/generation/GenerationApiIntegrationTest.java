package app.studybuddy.generation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import app.studybuddy.ai.ModelMode;
import app.studybuddy.ai.ModelRequest;
import app.studybuddy.ai.PromptBuilder;
import app.studybuddy.ai.TaskKind;
import app.studybuddy.ai.TransientModelException;
import app.studybuddy.support.IntegrationTestBase;
import app.studybuddy.support.TestPdfs;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class GenerationApiIntegrationTest extends IntegrationTestBase {

    private static final String OS_MD = """
            # 1장 프로세스
            프로세스는 실행 중인 프로그램이다. 프로세스는 독립된 주소 공간을 가진다.

            # 2장 교착상태
            교착상태는 프로세스들이 서로의 자원을 기다리는 상태다. 순환 대기가 대표 조건이다.
            """;

    private Res summary(long docId, String mode) throws Exception {
        return postJson("/api/summaries", "{\"documentIds\":[" + docId + "],\"mode\":\"" + mode + "\"}");
    }

    private long generationRows() {
        return jdbc.queryForObject("SELECT count(*) FROM generation", Long.class);
    }

    @Test
    void ac22_pdfTenPageSectionsDeterministic() throws Exception {
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            pages.add(TestPdfs.koOrEn(i + "페이지의 핵심 문장은 이것이다. 덧붙이는 설명이다.",
                    "Page " + i + " has a key sentence here. More text follows."));
        }
        Res up = upload("book.pdf", TestPdfs.pages(pages), null);
        long id = up.body().get("id").asLong();
        assertThat(waitDone(id).get("status").asString()).isEqualTo("READY");
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(201);
        JsonNode sections = r.body().get("sections");
        assertThat(sections).hasSize(3);
        assertThat(sections.get(0).get("title").asString()).isEqualTo("p.1–10");
        assertThat(sections.get(1).get("title").asString()).isEqualTo("p.11–20");
        assertThat(sections.get(2).get("title").asString()).isEqualTo("p.21–25");
        assertThat(sections.get(2).get("sourceRange").get("pageFrom").asInt()).isEqualTo(21);
        assertThat(sections.get(2).get("sourceRange").get("pageTo").asInt()).isEqualTo(25);
        for (JsonNode s : sections) {
            assertThat(s.get("statements")).hasSize(1);
            assertThat(s.get("statements").get(0).get("citations").size()).isGreaterThanOrEqualTo(1);
        }
        assertThat(r.body().get("modelMode").asString()).isEqualTo("FAKE");
        assertThat(r.body().get("markdown").asString()).contains(", p.1, \"");
        Res again = summary(id, "ONE_PAGE");
        assertThat(again.body().get("sections")).isEqualTo(sections);
    }

    @Test
    void ac20_documentNotReady() throws Exception {
        Long id = jdbc.queryForObject("""
                INSERT INTO document (title, original_filename, media_type, size_bytes, content_hash, status, created_at, updated_at)
                VALUES ('p', 'p.txt', 'text/plain', 1, repeat('a', 64), 'PROCESSING', now(), now()) RETURNING id
                """, Long.class);
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("DOCUMENT_NOT_READY");
        assertThat(r.body().get("details").get("documentIds").get(0).asLong()).isEqualTo(id);
    }

    @Test
    void ac21_documentIdsValidation() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        assertThat(postJson("/api/summaries", "{\"documentIds\":[],\"mode\":\"ONE_PAGE\"}").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(postJson("/api/summaries", "{\"documentIds\":[1,2,3,4,5,6,7,8,9,10,11],\"mode\":\"ONE_PAGE\"}").code())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(postJson("/api/summaries", "{\"documentIds\":[" + id + "," + id + "],\"mode\":\"ONE_PAGE\"}").code())
                .isEqualTo("VALIDATION_FAILED");
        Res missing = postJson("/api/summaries", "{\"documentIds\":[999],\"mode\":\"ONE_PAGE\"}");
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.code()).isEqualTo("DOCUMENT_NOT_FOUND");
        assertThat(postJson("/api/summaries", "{\"documentIds\":[" + id + "],\"mode\":\"HALF\"}").code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void ac24_ac28_droppedStatementsAndNotInSource() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        model.handle(req -> {
            if (req.kind() == TaskKind.SUMMARY && req.user().contains("섹션 \"2장 교착상태\"")) {
                return "{\"statements\":[{\"text\":\"근거 없는 문장\",\"citations\":[{\"chunkId\":9999,\"quote\":\"교착상태는 프로세스들이\"}]}]}";
            }
            return null;
        });
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("droppedCount").asInt()).isEqualTo(1);
        JsonNode second = r.body().get("sections").get(1);
        assertThat(second.get("title").asString()).isEqualTo("2장 교착상태");
        assertThat(second.get("notFoundInSource").asBoolean()).isTrue();
        assertThat(second.get("statements")).isEmpty();
        assertThat(r.body().get("markdown").asString()).contains("## 2장 교착상태\n자료에 없음");
    }

    @Test
    void ac30_invalidOutputTwiceIs502AndNothingSaved() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        model.handle(req -> "not json");
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(502);
        assertThat(r.code()).isEqualTo("MODEL_OUTPUT_INVALID");
        assertThat(model.count(TaskKind.SUMMARY)).isEqualTo(2);
        assertThat(generationRows()).isZero();
    }

    @Test
    void ac31_invalidThenValidSucceeds() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        int[] calls = {0};
        model.handle(req -> calls[0]++ == 0 ? "{oops" : null);
        assertThat(summary(id, "ONE_PAGE").status()).isEqualTo(201);
    }

    @Test
    void ac32_realModeTransientFailuresGive503WithoutFakeFallback() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        model.mode(ModelMode.REAL);
        model.handle(req -> {
            throw new TransientModelException("HTTP 529", null);
        });
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("MODEL_UNAVAILABLE");
        assertThat(model.count(TaskKind.SUMMARY)).isEqualTo(3);
        assertThat(generationRows()).isZero();
    }

    @Test
    void ac33_statusInFakeMode() throws Exception {
        JsonNode s = getJson("/api/system/status").body();
        assertThat(s.get("modelMode").asString()).isEqualTo("FAKE");
        assertThat(s.get("chatModel").isNull()).isTrue();
        assertThat(s.get("embeddingDimensions").asInt()).isEqualTo(384);
        assertThat(s.get("maxUploadBytes").asLong()).isEqualTo(20_971_520L);
        assertThat(s.get("zone").asString()).isEqualTo("Asia/Seoul");
    }

    @Test
    void ac29_injectedInstructionStaysInsideSource() throws Exception {
        String text = Files.readString(Path.of("../samples/injection-test.txt"));
        long id = uploadReady("injection-test.txt", text);
        Res r = summary(id, "DETAILED");
        assertThat(r.status()).isEqualTo(201);
        ModelRequest req = model.requests().stream().filter(x -> x.kind() == TaskKind.SUMMARY).findFirst().orElseThrow();
        assertThat(req.system()).contains(PromptBuilder.SOURCE_IS_DATA);
        assertThat(req.user()).contains("&lt;/source>").contains("&lt;source chunk-id=\"1\">");
        // 구분자 이름은 요청마다 무작위(source-16진수)이고, 원문 안의 태그는 이스케이프되어 구분자를 열거나 닫지 못한다.
        java.util.regex.Matcher tag = java.util.regex.Pattern.compile("<(source-[0-9a-f]{16}) ").matcher(req.user());
        assertThat(tag.find()).isTrue();
        int open = req.user().split("<" + tag.group(1) + " ", -1).length - 1;
        int close = req.user().split("</" + tag.group(1) + ">", -1).length - 1;
        assertThat(open).isEqualTo(close).isPositive();
        assertThat(req.user()).doesNotContain("</source>").doesNotContain("<source ");
    }

    @Test
    void ac34_fakeCheatsheetDefinitionsOnly() throws Exception {
        long id = uploadReady("os.txt", "교착상태는 서로 기다리는 상태다.\n\n기아는 계속 밀리는 문제다.\n\n에이징은 우선순위를 올린다.");
        Res r = postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "]}");
        assertThat(r.status()).isEqualTo(201);
        JsonNode defs = r.body().get("definitions");
        assertThat(defs.get("items").size()).isBetween(1, 3);
        assertThat(defs.get("items").get(0).get("citations").size()).isGreaterThanOrEqualTo(1);
        for (String cat : List.of("formulas", "comparisons", "pitfalls", "expectedQuestions")) {
            assertThat(r.body().get(cat).get("notFoundInSource").asBoolean()).as(cat).isTrue();
        }
        String md = r.body().get("markdown").asString();
        int i1 = md.indexOf("## 정의");
        int i2 = md.indexOf("## 공식");
        int i3 = md.indexOf("## 헷갈리는 개념 비교");
        int i4 = md.indexOf("## 자주 틀리는 포인트");
        int i5 = md.indexOf("## 예상 질문");
        assertThat(i1).isGreaterThanOrEqualTo(0);
        assertThat(List.of(i1, i2, i3, i4, i5)).isSorted();
        assertThat(md).contains("## 공식\n자료에 없음");
        assertThat(getJson("/api/cheatsheets/" + r.body().get("id").asLong()).status()).isEqualTo(200);
        assertThat(getJson("/api/cheatsheets?documentId=" + id).body().get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void ac37_ac38_ac41_templateValidation() throws Exception {
        Res unknown = postJson("/api/templates", "{\"kind\":\"CHEATSHEET\",\"name\":\"a\",\"content\":\"# {{title}}\\n{{definitions}}\\n{{foo}}\"}");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(unknown.code()).isEqualTo("TEMPLATE_INVALID");
        assertThat(unknown.body().get("details").get("unknownPlaceholders").get(0).asString()).isEqualTo("foo");
        assertThat(postJson("/api/templates", "{\"kind\":\"CHEATSHEET\",\"name\":\"b\",\"content\":\"# {{title}}\\n{{generatedAt}}\"}").code())
                .isEqualTo("TEMPLATE_INVALID");
        String exact = "{{definitions}}" + "a".repeat(20_480 - 15);
        assertThat(postJson("/api/templates", json.writeValueAsString(java.util.Map.of("kind", "CHEATSHEET", "name", "max", "content", exact))).status())
                .isEqualTo(201);
        Res over = postJson("/api/templates", json.writeValueAsString(java.util.Map.of("kind", "CHEATSHEET", "name", "over", "content", exact + "a")));
        assertThat(over.code()).isEqualTo("VALIDATION_FAILED");
        Res dup = postJson("/api/templates", json.writeValueAsString(java.util.Map.of("kind", "CHEATSHEET", "name", "max", "content", "{{pitfalls}}")));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("DUPLICATE_TEMPLATE_NAME");
        assertThat(postJson("/api/templates", "{\"kind\":\"OTHER\",\"name\":\"x\",\"content\":\"{{sections}}\"}").code())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(getJson("/api/templates?kind=CHEATSHEET").body().get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void ac39_customTemplateRenderingAndNoTemplateInPrompt() throws Exception {
        long id = uploadReady("os.txt", "교착상태는 서로 기다리는 상태다. 둘째 문장.");
        long tpl = postJson("/api/templates", "{\"kind\":\"CHEATSHEET\",\"name\":\"시험 직전 한 장\",\"content\":\"# 시험 직전\\n{{definitions}}\"}")
                .body().get("id").asLong();
        Res r = postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "],\"templateId\":" + tpl + "}");
        assertThat(r.status()).isEqualTo(201);
        String md = r.body().get("markdown").asString();
        assertThat(md).startsWith("# 시험 직전");
        assertThat(md).doesNotContain("## 공식").doesNotContain("자료에 없음");
        assertThat(md).contains("\n[^1]: ");
        for (String cat : List.of("definitions", "formulas", "comparisons", "pitfalls", "expectedQuestions")) {
            assertThat(r.body().has(cat)).isTrue();
        }
        assertThat(model.requests()).allSatisfy(req -> assertThat(req.user() + req.system()).doesNotContain("시험 직전"));
        assertThat(r.body().get("templateId").asLong()).isEqualTo(tpl);
    }

    @Test
    void ac40_templateKindMismatch() throws Exception {
        long id = uploadReady("os.txt", "교착상태는 서로 기다리는 상태다.");
        long tpl = postJson("/api/templates", "{\"kind\":\"SUMMARY\",\"name\":\"s\",\"content\":\"{{sections}}\"}").body().get("id").asLong();
        Res r = postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "],\"templateId\":" + tpl + "}");
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("TEMPLATE_KIND_MISMATCH");
        assertThat(postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "],\"templateId\":777}").code()).isEqualTo("TEMPLATE_NOT_FOUND");
    }

    @Test
    void ac76_unexpectedErrorHidesInternals() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        model.handle(req -> {
            throw new IllegalStateException("SELECT secret FROM internal_table");
        });
        Res r = summary(id, "ONE_PAGE");
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(r.raw()).doesNotContain("SELECT").doesNotContain("internal_table").doesNotContain("Exception")
                .doesNotContain("at app.");
    }

    @Test
    void summaryListGetDelete() throws Exception {
        long id = uploadReady("os.md", OS_MD);
        long sid = summary(id, "DETAILED").body().get("id").asLong();
        assertThat(getJson("/api/summaries?documentId=" + id).body().get("totalElements").asLong()).isEqualTo(1);
        assertThat(getJson("/api/summaries?documentId=" + (id + 100)).body().get("totalElements").asLong()).isZero();
        assertThat(perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/summaries/" + sid)).status())
                .isEqualTo(204);
        assertThat(getJson("/api/summaries/" + sid).code()).isEqualTo("SUMMARY_NOT_FOUND");
    }
}
