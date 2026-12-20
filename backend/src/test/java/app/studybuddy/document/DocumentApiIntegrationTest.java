package app.studybuddy.document;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import app.studybuddy.embedding.Vectors;
import app.studybuddy.support.IntegrationTestBase;
import app.studybuddy.support.TestPdfs;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

class DocumentApiIntegrationTest extends IntegrationTestBase {

    @Test
    void ac1_pdfUploadIsProcessedToReady() throws Exception {
        byte[] pdf = TestPdfs.pages(List.of(
                TestPdfs.koOrEn("교착상태는 프로세스가 서로의 자원을 기다리는 상태다.", "Deadlock means processes wait forever."),
                TestPdfs.koOrEn("상호 배제는 한 번에 하나만 자원을 쓰는 조건이다.", "Mutual exclusion allows one user."),
                TestPdfs.koOrEn("순환 대기는 원형으로 기다리는 조건이다.", "Circular wait forms a cycle.")));
        Res r = upload("os.pdf", pdf, null);
        assertThat(r.status()).isEqualTo(202);
        assertThat(r.body().get("status").asString()).isEqualTo("UPLOADED");
        assertThat(r.body().get("mediaType").asString()).isEqualTo("application/pdf");
        assertThat(r.body().get("title").asString()).isEqualTo("os");
        JsonNode doc = waitDone(r.body().get("id").asLong());
        assertThat(doc.get("status").asString()).isEqualTo("READY");
        assertThat(doc.get("pageCount").asInt()).isEqualTo(3);
        assertThat(doc.get("chunkCount").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(doc.get("createdAt").asString()).endsWith("+09:00");
    }

    @Test
    void ac2_ac3_unsupportedTypesCreateNoRow() throws Exception {
        Res fake = upload("fake.pdf", "not a pdf".getBytes(StandardCharsets.UTF_8), null);
        assertThat(fake.status()).isEqualTo(415);
        assertThat(fake.code()).isEqualTo("UNSUPPORTED_FILE_TYPE");
        assertThat(fake.raw()).contains("\"type\":\"about:blank\"").contains("\"instance\":\"/api/documents\"");
        Res docx = upload("notes.docx", "PK".getBytes(StandardCharsets.UTF_8), null);
        assertThat(docx.status()).isEqualTo(415);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document", Long.class)).isZero();
    }

    @Test
    void ac4_upperCaseTxtWithBom() throws Exception {
        byte[] body = "\uFEFF캐시는 빠른 기억장치다.".getBytes(StandardCharsets.UTF_8);
        Res r = upload("NOTE.TXT", body, null);
        assertThat(r.status()).isEqualTo(202);
        assertThat(r.body().get("mediaType").asString()).isEqualTo("text/plain");
    }

    @Test
    void ac5_eucKrRejected() throws Exception {
        Res r = upload("old.txt", "교착상태".getBytes(Charset.forName("EUC-KR")), null);
        assertThat(r.status()).isEqualTo(415);
    }

    @Test
    void ac6_emptyFile() throws Exception {
        Res r = upload("empty.txt", new byte[0], null);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("EMPTY_FILE");
    }

    @Test
    void ac7_ac8_sizeLimit() throws Exception {
        byte[] exact = new byte[20_971_520];
        Arrays.fill(exact, (byte) 'a');
        assertThat(upload("max.txt", exact, null).status()).isEqualTo(202);
        byte[] over = new byte[20_971_521];
        Arrays.fill(over, (byte) 'b');
        Res r = upload("over.txt", over, null);
        assertThat(r.status()).isEqualTo(413);
        assertThat(r.code()).isEqualTo("FILE_TOO_LARGE");
        assertThat(r.body().get("details").get("maxBytes").asLong()).isEqualTo(20_971_520L);
        assertThat(r.body().get("details").get("actualBytes").asLong()).isEqualTo(20_971_521L);
    }

    @Test
    void ac9_duplicateContentIsRejectedEvenWithOtherNameAndTitle() throws Exception {
        long id = uploadReady("os.md", "# 교착상태\n교착상태는 순환 대기로 생긴다.");
        Res dup = upload("copy.md", "# 교착상태\n교착상태는 순환 대기로 생긴다.".getBytes(StandardCharsets.UTF_8), "다른 제목");
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("DUPLICATE_DOCUMENT");
        assertThat(dup.body().get("details").get("existingDocumentId").asLong()).isEqualTo(id);
    }

    @Test
    void ac10_failedDuplicateIsReplaced() throws Exception {
        byte[] scanned = TestPdfs.pages(Arrays.asList(null, null));
        long failed = upload("scan.pdf", scanned, null).body().get("id").asLong();
        assertThat(waitDone(failed).get("status").asString()).isEqualTo("FAILED");
        Res again = upload("scan.pdf", scanned, null);
        assertThat(again.status()).isEqualTo(202);
        assertThat(again.body().get("id").asLong()).isNotEqualTo(failed);
        Res old = getJson("/api/documents/" + failed);
        assertThat(old.status()).isEqualTo(404);
        assertThat(old.code()).isEqualTo("DOCUMENT_NOT_FOUND");
    }

    @Test
    void ac11_concurrentDuplicateUploads() throws Exception {
        byte[] bytes = "동시에 올리는 같은 파일 내용입니다.".getBytes(StandardCharsets.UTF_8);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                tasks.add(() -> upload("same.txt", bytes, null).status());
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(tasks)) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        } finally {
            pool.shutdown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document", Long.class)).isEqualTo(1);
    }

    @Test
    void ac12_scannedPdfFailsWithEmptyDocument() throws Exception {
        long id = upload("scan2.pdf", TestPdfs.pages(Arrays.asList(null, null)), null).body().get("id").asLong();
        JsonNode doc = waitDone(id);
        assertThat(doc.get("status").asString()).isEqualTo("FAILED");
        assertThat(doc.get("failureCode").asString()).isEqualTo("EMPTY_DOCUMENT");
        assertThat(doc.get("pageCount").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunk", Long.class)).isZero();
    }

    @Test
    void ac13_markdownChunkHeadingPath() throws Exception {
        long id = uploadReady("os.md", "# 1장 프로세스\n## 1.2 스케줄링\n" + "라운드 로빈은 시간 할당량을 돌아가며 준다. ".repeat(4));
        JsonNode chunk = getJson("/api/documents/" + id + "/chunks").body().get("items").get(0);
        assertThat(chunk.get("headingPath").asString()).isEqualTo("1장 프로세스 > 1.2 스케줄링");
        assertThat(chunk.get("page").isNull()).isTrue();
    }

    @Test
    void ac14_ac15_pdfChunkBoundariesAndOverlap() throws Exception {
        String page1 = TestPdfs.sentences(TestPdfs.koOrEn("교착상태 예시 문장 #번은 순환 대기를 설명한다.",
                "Deadlock example sentence # explains circular wait."), 1200);
        String page2 = TestPdfs.koOrEn("둘째 페이지는 짧은 글이다.", "Second page is short.");
        long id = upload("long.pdf", TestPdfs.pages(List.of(page1, page2)), null).body().get("id").asLong();
        assertThat(waitDone(id).get("status").asString()).isEqualTo("READY");
        JsonNode items = getJson("/api/documents/" + id + "/chunks?size=100").body().get("items");
        List<JsonNode> page1Chunks = new ArrayList<>();
        int page2Count = 0;
        for (int i = 0; i < items.size(); i++) {
            JsonNode c = items.get(i);
            assertThat(c.get("seq").asInt()).isEqualTo(i);
            assertThat(c.get("charCount").asInt()).isLessThanOrEqualTo(500);
            if (c.get("page").asInt() == 2) {
                page2Count++;
            } else {
                page1Chunks.add(c);
                assertThat(c.get("content").asString()).doesNotContain(page2);
            }
        }
        assertThat(page2Count).isEqualTo(1);
        for (int k = 0; k + 1 < page1Chunks.size(); k++) {
            String a = page1Chunks.get(k).get("content").asString();
            String b = page1Chunks.get(k + 1).get("content").asString();
            assertThat(b.substring(0, 50)).isEqualTo(a.substring(a.length() - 50));
        }
    }

    @Test
    void ac16_storedEmbeddingsAre384DimUnitNorm() throws Exception {
        long id = uploadReady("e.txt", "임베딩 차원과 노름을 확인하는 문장입니다.");
        String vec = jdbc.queryForObject("SELECT embedding::text FROM document_chunk WHERE document_id = ?", String.class, id);
        float[] v = Vectors.fromPgVector(vec);
        assertThat(v).hasSize(384);
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.001));
    }

    @Test
    void ac17_ac18_searchValidationAndFilters() throws Exception {
        long a = uploadReady("a.txt", "교착상태 조건은 상호 배제와 순환 대기이다.");
        uploadReady("b.txt", "교착상태 조건을 다른 자료에서도 설명한다.");
        Res r = getJson("/api/search?q=" + enc("교착상태 조건") + "&documentIds=" + a + "&topK=3");
        assertThat(r.status()).isEqualTo(200);
        JsonNode items = r.body().get("items");
        assertThat(items.size()).isBetween(1, 3);
        double prev = 2;
        for (JsonNode it : items) {
            assertThat(it.get("documentId").asLong()).isEqualTo(a);
            assertThat(it.get("score").asDouble()).isLessThanOrEqualTo(prev).isGreaterThanOrEqualTo(0.30);
            prev = it.get("score").asDouble();
        }
        assertThat(getJson("/api/search?q=x&topK=0").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(getJson("/api/search?q=x&topK=21").code()).isEqualTo("VALIDATION_FAILED");
        Res blank = getJson("/api/search?q=" + enc("   "));
        assertThat(blank.status()).isEqualTo(400);
        assertThat(blank.body().get("details").get("fieldErrors").get(0).get("field").asString()).isEqualTo("q");
        assertThat(getJson("/api/search?q=" + enc("전혀 무관한 질의")).body().get("items")).isEmpty();
    }

    @Test
    void ac19_deletingDocumentKeepsSummarySnapshot() throws Exception {
        long id = uploadReady("os.md", "# 1장\n프로세스는 실행 중인 프로그램이다. 둘째 문장.");
        Res s = postJson("/api/summaries", "{\"documentIds\":[" + id + "],\"mode\":\"ONE_PAGE\"}");
        assertThat(s.status()).isEqualTo(201);
        long summaryId = s.body().get("id").asLong();
        JsonNode cite = s.body().get("sections").get(0).get("statements").get(0).get("citations").get(0);

        assertThat(perform(delete("/api/documents/" + id)).status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunk WHERE document_id = ?", Long.class, id)).isZero();
        Res after = getJson("/api/summaries/" + summaryId);
        assertThat(after.status()).isEqualTo(200);
        JsonNode cite2 = after.body().get("sections").get(0).get("statements").get(0).get("citations").get(0);
        assertThat(cite2.get("documentTitle")).isEqualTo(cite.get("documentTitle"));
        assertThat(cite2.get("quote")).isEqualTo(cite.get("quote"));
        assertThat(cite2.get("page")).isEqualTo(cite.get("page"));
        Res chunk = getJson("/api/chunks/" + cite2.get("chunkId").asLong());
        assertThat(chunk.status()).isEqualTo(404);
        assertThat(chunk.code()).isEqualTo("CHUNK_NOT_FOUND");
        assertThat(perform(delete("/api/documents/" + id)).code()).isEqualTo("DOCUMENT_NOT_FOUND");
    }

    @Test
    void ac75_allRowsOwnedByLocal() throws Exception {
        long id = uploadReady("o.md", "# 1장\n소유자 확인용 문장이다. 둘째 문장이다.");
        postJson("/api/summaries", "{\"documentIds\":[" + id + "],\"mode\":\"ONE_PAGE\"}");
        postJson("/api/templates", "{\"kind\":\"SUMMARY\",\"name\":\"t\",\"content\":\"{{sections}}\"}");
        for (String table : List.of("document", "template", "generation", "quiz", "review_item")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE owner_id <> 'local'", Long.class))
                    .as(table).isZero();
        }
    }

    @Test
    void listAndPagingValidation() throws Exception {
        uploadReady("l.txt", "목록 확인 문장.");
        Res list = getJson("/api/documents?page=0&size=1");
        assertThat(list.body().get("totalElements").asLong()).isEqualTo(1);
        assertThat(list.body().get("size").asInt()).isEqualTo(1);
        assertThat(getJson("/api/documents?size=101").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(getJson("/api/documents/abc").code()).isEqualTo("VALIDATION_FAILED");
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
