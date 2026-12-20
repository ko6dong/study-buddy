package app.studybuddy.document;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;
import app.studybuddy.embedding.Vectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** document_chunk 테이블. 임베딩도 바인드 파라미터(::vector 캐스트)로만 넘긴다. */
@Repository
public class ChunkRepository {

    private static final String SELECT = """
            SELECT c.id, c.document_id, d.title AS document_title, c.seq, c.page, c.heading_path, c.content,
                   c.char_count, c.section_seq, c.section_title, c.section_path
            FROM document_chunk c JOIN document d ON d.id = c.document_id
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public ChunkRepository(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    public void insertAll(long documentId, List<ChunkDraft> drafts, List<float[]> embeddings, OffsetDateTime now) {
        List<Object[]> args = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            ChunkDraft d = drafts.get(i);
            args.add(new Object[] {documentId, d.seq(), d.page(), d.headingPath(), d.content(), d.charCount(),
                    Vectors.toPgVector(embeddings.get(i)), d.sectionSeq(), d.sectionTitle(), d.sectionPath(), now});
        }
        template.batchUpdate("""
                INSERT INTO document_chunk (document_id, seq, page, heading_path, content, char_count, embedding,
                                            section_seq, section_title, section_path, created_at)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS vector), ?, ?, ?, ?)
                """, args, new int[] {java.sql.Types.BIGINT, java.sql.Types.INTEGER, java.sql.Types.INTEGER,
                java.sql.Types.VARCHAR, java.sql.Types.VARCHAR, java.sql.Types.INTEGER, java.sql.Types.VARCHAR,
                java.sql.Types.INTEGER, java.sql.Types.VARCHAR, java.sql.Types.VARCHAR,
                java.sql.Types.TIMESTAMP_WITH_TIMEZONE});
    }

    public Optional<ChunkRow> findById(long chunkId) {
        return jdbc.sql(SELECT + " WHERE d.owner_id = :owner AND c.id = :id")
                .param("owner", Owner.LOCAL).param("id", chunkId)
                .query(ChunkRepository::map).optional();
    }

    public List<ChunkRow> findByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT + " WHERE d.owner_id = :owner AND c.id IN (:ids)")
                .param("owner", Owner.LOCAL).param("ids", ids)
                .query(ChunkRepository::map).list();
    }

    public List<ChunkRow> listByDocument(long documentId, int page, int size) {
        return jdbc.sql(SELECT + " WHERE d.owner_id = :owner AND c.document_id = :doc ORDER BY c.seq LIMIT :limit OFFSET :offset")
                .param("owner", Owner.LOCAL).param("doc", documentId)
                .param("limit", size).param("offset", (long) page * size)
                .query(ChunkRepository::map).list();
    }

    /** 한 자료의 청크 전체 (seq 순). */
    public List<ChunkRow> listAllByDocument(long documentId) {
        return jdbc.sql(SELECT + " WHERE d.owner_id = :owner AND c.document_id = :doc ORDER BY c.seq")
                .param("owner", Owner.LOCAL).param("doc", documentId)
                .query(ChunkRepository::map).list();
    }

    public long countByDocument(long documentId) {
        return jdbc.sql("SELECT count(*) FROM document_chunk WHERE document_id = :doc")
                .param("doc", documentId).query(Long.class).single();
    }

    public record Scored(ChunkRow chunk, double score) {
    }

    /** R9: 코사인 유사도 = 1 - (embedding <=> query). READY 자료만. 점수 내림차순, 같으면 chunkId 오름차순. */
    public List<Scored> search(float[] query, List<Long> documentIds, int topK, double minScore) {
        String vec = Vectors.toPgVector(query);
        boolean filter = documentIds != null && !documentIds.isEmpty();
        String sql = """
                SELECT * FROM (
                    SELECT c.id, c.document_id, d.title AS document_title, c.seq, c.page, c.heading_path, c.content,
                           c.char_count, c.section_seq, c.section_title, c.section_path,
                           1 - (c.embedding <=> CAST(:vec AS vector)) AS score
                    FROM document_chunk c JOIN document d ON d.id = c.document_id
                    WHERE d.owner_id = :owner AND d.status = 'READY'
                """ + (filter ? " AND c.document_id IN (:ids)" : "") + """
                ) s
                WHERE s.score >= :minScore
                ORDER BY s.score DESC, s.id ASC
                LIMIT :topK
                """;
        JdbcClient.StatementSpec spec = jdbc.sql(sql)
                .param("vec", vec).param("owner", Owner.LOCAL).param("minScore", minScore).param("topK", topK);
        if (filter) {
            spec = spec.param("ids", documentIds);
        }
        return spec.query((rs, i) -> new Scored(map(rs, i), rs.getDouble("score"))).list();
    }

    /** 검증·테스트용: 저장된 임베딩 */
    public Optional<float[]> embedding(long chunkId) {
        return jdbc.sql("SELECT embedding::text FROM document_chunk WHERE id = :id")
                .param("id", chunkId).query(String.class).optional().map(Vectors::fromPgVector);
    }

    static ChunkRow map(ResultSet rs, int i) throws SQLException {
        return new ChunkRow(rs.getLong("id"), rs.getLong("document_id"), rs.getString("document_title"),
                rs.getInt("seq"), (Integer) rs.getObject("page"), rs.getString("heading_path"),
                rs.getString("content"), rs.getInt("char_count"), rs.getInt("section_seq"),
                rs.getString("section_title"), rs.getString("section_path"));
    }
}
