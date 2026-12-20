package app.studybuddy.document;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;

import app.studybuddy.support.IntegrationTestBase;
import app.studybuddy.support.TestPdfs;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

/** 보안 검토: 처리 중 삭제하면 처리도 멈춘다, 페이지 수 한도. */
class IngestLimitsIntegrationTest extends IntegrationTestBase {

    @Test
    void deletingDocumentStopsItsProcessing() throws Exception {
        // 문장이 많은 큰 TXT: 청크 나누기·임베딩에 시간이 걸린다.
        byte[] big = "교착상태는 네 조건이 모두 성립할 때 생긴다. 스케줄러는 시간 할당량을 돌아가며 준다.\n"
                .repeat(150_000).getBytes(StandardCharsets.UTF_8);
        long id = upload("big.txt", big, null).body().get("id").asLong();
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!"PROCESSING".equals(getJson("/api/documents/" + id).body().path("status").asString())) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(10);
        }
        assertThat(perform(delete("/api/documents/" + id)).status()).isEqualTo(204);
        // 삭제 표시를 본 처리는 다음 확인 지점(청크·임베딩 묶음마다)에서 바로 끝난다.
        assertThat(ingestTracker.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunk WHERE document_id = ?", Long.class, id))
                .isZero();
        assertThat(getJson("/api/documents/" + id).code()).isEqualTo("DOCUMENT_NOT_FOUND");
    }

    @Test
    void pdfOverPageLimitFailsAsTooLarge() throws Exception {
        byte[] pdf = TestPdfs.pages(Collections.nCopies(2001, "p"));
        Res r = upload("many-pages.pdf", pdf, null);
        assertThat(r.status()).isEqualTo(202);
        JsonNode doc = waitDone(r.body().get("id").asLong());
        assertThat(doc.get("status").asString()).isEqualTo("FAILED");
        assertThat(doc.get("failureCode").asString()).isEqualTo("DOCUMENT_TOO_LARGE");
    }
}
