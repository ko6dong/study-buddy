package app.studybuddy.generation;

import app.studybuddy.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 보안 검토(REAL 모드 비용): 요약본·족보 한 요청의 모델 호출 수·청크 수 상한. 넘으면 모델을 부르지 않고 422. */
class GenerationBudgetIntegrationTest extends IntegrationTestBase {

    @Test
    void summaryOverCallLimitIsRejectedBeforeAnyModelCall() throws Exception {
        // 섹션 21개 → 요약 호출 21회 (기본 상한 20회)
        StringBuilder md = new StringBuilder();
        for (int i = 1; i <= 21; i++) {
            md.append("## ").append(i).append("절\n").append(i).append("절의 내용은 교착상태 조건 설명이다.\n\n");
        }
        long id = uploadReady("many-sections.md", md.toString());
        Res r = postJson("/api/summaries", "{\"documentIds\":[" + id + "],\"mode\":\"DETAILED\"}");
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.code()).isEqualTo("GENERATION_TOO_LARGE");
        assertThat(r.body().get("detail").asString()).contains("모델 호출 21회(최대 20회)");
        assertThat(r.body().get("details").get("requiredCalls").asInt()).isEqualTo(21);
        assertThat(r.body().get("details").get("maxCalls").asInt()).isEqualTo(20);
        assertThat(model.requests()).isEmpty();

        // 족보는 40청크씩 묶으므로 같은 자료는 1회로 된다.
        assertThat(postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "]}").status()).isEqualTo(201);
    }

    @Test
    void cheatsheetOverChunkLimitIsRejected() throws Exception {
        // 청크 801개 (기본 상한 800개): 짧은 문단 하나가 청크 하나가 되도록 문단마다 450자 이상
        String para = "교착상태 문단입니다. ".repeat(40);
        StringBuilder txt = new StringBuilder();
        for (int i = 0; i < 801; i++) {
            txt.append(i).append(' ').append(para).append("\n\n");
        }
        long id = uploadReady("many-chunks.txt", txt.toString());
        long chunks = jdbc.queryForObject("SELECT count(*) FROM document_chunk WHERE document_id = ?", Long.class, id);
        assertThat(chunks).isGreaterThan(800);
        Res r = postJson("/api/cheatsheets", "{\"documentIds\":[" + id + "]}");
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.code()).isEqualTo("GENERATION_TOO_LARGE");
        assertThat(model.requests()).isEmpty();
    }
}
