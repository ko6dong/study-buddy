package app.studybuddy.document;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import app.studybuddy.embedding.Vectors;
import app.studybuddy.support.IntegrationTestBase;
import app.studybuddy.support.TestBeans;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 검색 SQL 이 HNSW 인덱스(ix_chunk_embedding)를 쓰는지 EXPLAIN 으로 확인하고, 결과가 정확 검색(전체 비교)과 같은지 본다.
 */
class SearchIndexIntegrationTest extends IntegrationTestBase {

    static final int DIM = 384;
    static final int CHUNKS_PER_DOC = 1500;

    @Autowired
    ChunkRepository chunks;
    @Autowired
    JdbcClient jdbcClient;
    @Autowired
    TransactionTemplate tx;

    long doc(String status, int n, Random rnd) {
        OffsetDateTime t = TestBeans.DEFAULT_NOW.atOffset(ZoneOffset.UTC);
        long id = jdbc.queryForObject("""
                INSERT INTO document (title, original_filename, media_type, size_bytes, content_hash, status,
                                      created_at, updated_at)
                VALUES ('d', 'd.txt', 'text/plain', 1, md5(random()::text) || md5(random()::text), ?, ?, ?)
                RETURNING id
                """, Long.class, status, t, t);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add(new Object[] {id, i, "c" + i, Vectors.toPgVector(random(rnd)), t});
        }
        jdbc.batchUpdate("""
                INSERT INTO document_chunk (document_id, seq, content, char_count, embedding, section_seq,
                                            section_title, created_at)
                VALUES (?, ?, ?, 2, CAST(? AS vector), 0, 's', ?)
                """, rows);
        return id;
    }

    static float[] random(Random rnd) {
        float[] v = new float[DIM];
        for (int i = 0; i < DIM; i++) {
            v[i] = (float) rnd.nextGaussian();
        }
        return Vectors.l2Normalize(v);
    }

    /** 행이 적은 테스트 DB 에서는 플래너가 전체 스캔을 고르므로, 인덱스를 "쓸 수 있는" 모양인지 보려고 seq scan 과 정렬을 비싸게 둔다(실제 DB 에서는 청크 약 2만 개에서 플래너가 스스로 인덱스를 골랐다). */
    <T> T withSeqScanOff(java.util.function.Supplier<T> body) {
        return tx.execute(s -> {
            jdbcClient.sql("SELECT set_config('enable_seqscan', 'off', true), set_config('enable_sort', 'off', true)").query((rs, i) -> 0).list();
            return body.get();
        });
    }

    String explain(String sql, boolean filter, float[] q, List<Long> ids) {
        return withSeqScanOff(() -> {
            chunks.applySearchSettings();
            JdbcClient.StatementSpec spec = jdbcClient.sql("EXPLAIN " + sql)
                    .param("vec", Vectors.toPgVector(q)).param("owner", "local").param("minScore", 0.0)
                    .param("candidates", ChunkRepository.candidates(8)).param("topK", 8);
            if (filter) {
                spec = spec.param("ids", ids);
            }
            return String.join("\n", spec.query(String.class).list());
        });
    }

    /** 고치기 전 모양: 점수를 하위 쿼리에서 계산해 거른 뒤 정렬 → 인덱스를 쓸 수 없다. */
    static final String OLD_SQL = """
            SELECT * FROM (
                SELECT c.id, 1 - (c.embedding <=> CAST(:vec AS vector)) AS score
                FROM document_chunk c JOIN document d ON d.id = c.document_id
                WHERE d.owner_id = :owner AND d.status = 'READY'
            ) s
            WHERE s.score >= :minScore AND :candidates > 0
            ORDER BY s.score DESC, s.id ASC
            LIMIT :topK
            """;

    @Test
    void searchQueryCanUseHnswIndex() {
        Random rnd = new Random(7);
        long a = doc("READY", CHUNKS_PER_DOC, rnd);
        long b = doc("READY", CHUNKS_PER_DOC, rnd);
        long processing = doc("PROCESSING", 200, rnd);
        jdbc.execute("ANALYZE document");
        jdbc.execute("ANALYZE document_chunk");
        float[] q = random(rnd);

        assertThat(explain(ChunkRepository.searchSql(false), false, q, null))
                .contains("Index Scan using ix_chunk_embedding");
        assertThat(explain(ChunkRepository.searchSql(true), true, q, List.of(b)))
                .contains("Index Scan using ix_chunk_embedding");
        assertThat(explain(OLD_SQL, false, q, null)).doesNotContain("ix_chunk_embedding");

        // 인덱스 경로에서도 거르기(documentIds·READY)와 개수(반복 인덱스 스캔)가 지켜진다.
        List<ChunkRepository.Scored> onlyB = withSeqScanOff(() -> chunks.search(q, List.of(b), 5, -1.0));
        assertThat(onlyB).hasSize(5).allMatch(s -> s.chunk().documentId() == b);
        assertThat(onlyB).isSortedAccordingTo(Comparator.comparingDouble(ChunkRepository.Scored::score).reversed());
        assertThat(withSeqScanOff(() -> chunks.search(q, List.of(processing), 5, -1.0))).isEmpty();
        assertThat(withSeqScanOff(() -> chunks.search(q, null, 8, -1.0)))
                .hasSize(8).allMatch(s -> s.chunk().documentId() == a || s.chunk().documentId() == b);
    }

    @Test
    void searchMatchesExactSearch() {
        Random rnd = new Random(42);
        long a = doc("READY", 300, rnd);
        long b = doc("READY", 300, rnd);
        long processing = doc("PROCESSING", 50, rnd);
        float[] q = random(rnd);

        assertThat(ids(chunks.search(q, null, 8, -1.0))).isEqualTo(exact(q, List.of(a, b), 8));
        assertThat(ids(chunks.search(q, List.of(b), 5, -1.0))).isEqualTo(exact(q, List.of(b), 5));
        assertThat(chunks.search(q, List.of(processing), 5, -1.0)).isEmpty();
        // 최소 점수는 바깥 쿼리에서 적용된다
        double third = chunks.search(q, null, 3, -1.0).get(2).score();
        assertThat(chunks.search(q, null, 8, third)).hasSize(3);
    }

    static List<Long> ids(List<ChunkRepository.Scored> s) {
        return s.stream().map(x -> x.chunk().id()).toList();
    }

    List<Long> exact(float[] q, List<Long> docs, int k) {
        record Row(long id, double score) {
        }
        List<Row> all = jdbcClient.sql("SELECT id, 1 - (embedding <=> CAST(:q AS vector)) AS score FROM document_chunk "
                        + "WHERE document_id IN (:docs)")
                .param("q", Vectors.toPgVector(q)).param("docs", docs)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getDouble("score"))).list();
        return all.stream().sorted(Comparator.comparingDouble(Row::score).reversed().thenComparingLong(Row::id))
                .limit(k).map(Row::id).toList();
    }
}
