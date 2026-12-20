package app.studybuddy.template;

import java.util.Map;

import app.studybuddy.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** 양식 수정 PUT /api/templates/{id} (3.5): 등록과 같은 검사, ID 유지, 기존 결과의 templateId 유지. */
class TemplateApiIntegrationTest extends IntegrationTestBase {

    Res putJson(String url, Object body) throws Exception {
        return perform(put(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    long create(String kind, String name, String content) throws Exception {
        Res r = postJson("/api/templates", Map.of("kind", kind, "name", name, "content", content));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asLong();
    }

    @Test
    void updateKeepsIdAndExistingResultsKeepTemplateId() throws Exception {
        long doc = uploadReady("os.txt", "교착상태는 서로 기다리는 상태다. 둘째 문장.");
        long tpl = create("CHEATSHEET", "시험 직전", "# 시험 직전\n{{definitions}}");
        Res sheet = postJson("/api/cheatsheets", "{\"documentIds\":[" + doc + "],\"templateId\":" + tpl + "}");
        assertThat(sheet.status()).isEqualTo(201);
        long sheetId = sheet.body().get("id").asLong();

        Res updated = putJson("/api/templates/" + tpl,
                Map.of("kind", "CHEATSHEET", "name", "  시험 전날  ", "content", "# 전날\n{{pitfalls}}"));
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.body().get("id").asLong()).isEqualTo(tpl);
        assertThat(updated.body().get("name").asString()).isEqualTo("시험 전날");
        assertThat(updated.body().get("content").asString()).isEqualTo("# 전날\n{{pitfalls}}");
        assertThat(getJson("/api/templates/" + tpl).body().get("name").asString()).isEqualTo("시험 전날");
        assertThat(getJson("/api/templates?kind=CHEATSHEET").body().get("totalElements").asLong()).isEqualTo(1);

        // 이미 만든 족보: templateId 와 저장된 markdown 이 그대로
        Res old = getJson("/api/cheatsheets/" + sheetId);
        assertThat(old.body().get("templateId").asLong()).isEqualTo(tpl);
        assertThat(old.body().get("markdown").asString()).startsWith("# 시험 직전");
        // 새로 만들면 고친 양식으로
        Res again = postJson("/api/cheatsheets", "{\"documentIds\":[" + doc + "],\"templateId\":" + tpl + "}");
        assertThat(again.body().get("markdown").asString()).startsWith("# 전날");
    }

    @Test
    void updateValidatesLikeCreate() throws Exception {
        long a = create("CHEATSHEET", "a", "{{definitions}}");
        create("CHEATSHEET", "b", "{{definitions}}");

        Res unknown = putJson("/api/templates/" + a, Map.of("kind", "CHEATSHEET", "name", "a", "content", "{{foo}}{{definitions}}"));
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(unknown.code()).isEqualTo("TEMPLATE_INVALID");

        String exact = "{{definitions}}" + "a".repeat(20_480 - 15);
        assertThat(putJson("/api/templates/" + a, Map.of("kind", "CHEATSHEET", "name", "a", "content", exact)).status())
                .isEqualTo(200);
        assertThat(putJson("/api/templates/" + a, Map.of("kind", "CHEATSHEET", "name", "a", "content", exact + "a")).code())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(putJson("/api/templates/" + a, Map.of("kind", "CHEATSHEET", "name", " ", "content", "{{pitfalls}}")).code())
                .isEqualTo("VALIDATION_FAILED");

        Res dup = putJson("/api/templates/" + a, Map.of("kind", "CHEATSHEET", "name", "b", "content", "{{pitfalls}}"));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("DUPLICATE_TEMPLATE_NAME");

        Res kind = putJson("/api/templates/" + a, Map.of("kind", "SUMMARY", "name", "a", "content", "{{sections}}"));
        assertThat(kind.status()).isEqualTo(400);
        assertThat(kind.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(kind.raw()).contains("\"field\":\"kind\"");

        Res missing = putJson("/api/templates/999", Map.of("kind", "CHEATSHEET", "name", "z", "content", "{{pitfalls}}"));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.code()).isEqualTo("TEMPLATE_NOT_FOUND");

        // 실패한 수정은 아무것도 바꾸지 않는다
        assertThat(getJson("/api/templates/" + a).body().get("content").asString()).isEqualTo(exact);
    }
}
