package app.studybuddy.generation;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** generation, generation_document 테이블 (요약본·족보). */
@Repository
public class GenerationRepository {

    public record Row(long id, String kind, String mode, Long templateId, String contentJson, String markdown,
                      String modelMode, String modelName, int droppedCount, OffsetDateTime createdAt,
                      List<Long> documentIds) {
    }

    private final JdbcClient jdbc;

    public GenerationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long insert(String kind, String mode, Long templateId, String contentJson, String markdown,
                       String modelMode, String modelName, int dropped, OffsetDateTime now, List<Long> documentIds) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO generation (owner_id, kind, mode, template_id, content_json, rendered_markdown,
                                                model_mode, model_name, dropped_count, created_at)
                        VALUES (:owner, :kind, :mode, :templateId, CAST(:content AS jsonb), :markdown,
                                :modelMode, :modelName, :dropped, :now)
                        """)
                .param("owner", Owner.LOCAL).param("kind", kind).param("mode", mode).param("templateId", templateId)
                .param("content", contentJson).param("markdown", markdown).param("modelMode", modelMode)
                .param("modelName", modelName).param("dropped", dropped).param("now", now)
                .update(keys, "id");
        long id = keys.getKey().longValue();
        for (int i = 0; i < documentIds.size(); i++) {
            jdbc.sql("INSERT INTO generation_document (generation_id, document_id, position) VALUES (:g, :d, :p)")
                    .param("g", id).param("d", documentIds.get(i)).param("p", i).update();
        }
        return id;
    }

    public Optional<Row> find(String kind, long id) {
        return jdbc.sql("""
                        SELECT id, kind, mode, template_id, content_json::text AS content_json, rendered_markdown,
                               model_mode, model_name, dropped_count, created_at
                        FROM generation WHERE owner_id = :owner AND kind = :kind AND id = :id
                        """)
                .param("owner", Owner.LOCAL).param("kind", kind).param("id", id)
                .query((rs, i) -> map(rs)).optional();
    }

    public List<Row> list(String kind, Long documentId, int page, int size) {
        return jdbc.sql("""
                        SELECT id, kind, mode, template_id, content_json::text AS content_json, rendered_markdown,
                               model_mode, model_name, dropped_count, created_at
                        FROM generation g WHERE owner_id = :owner AND kind = :kind
                          AND (CAST(:doc AS BIGINT) IS NULL OR EXISTS (
                               SELECT 1 FROM generation_document gd WHERE gd.generation_id = g.id AND gd.document_id = :doc))
                        ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("owner", Owner.LOCAL).param("kind", kind).param("doc", documentId)
                .param("limit", size).param("offset", (long) page * size)
                .query((rs, i) -> map(rs)).list();
    }

    public long count(String kind, Long documentId) {
        return jdbc.sql("""
                        SELECT count(*) FROM generation g WHERE owner_id = :owner AND kind = :kind
                          AND (CAST(:doc AS BIGINT) IS NULL OR EXISTS (
                               SELECT 1 FROM generation_document gd WHERE gd.generation_id = g.id AND gd.document_id = :doc))
                        """)
                .param("owner", Owner.LOCAL).param("kind", kind).param("doc", documentId)
                .query(Long.class).single();
    }

    public boolean delete(String kind, long id) {
        return jdbc.sql("DELETE FROM generation WHERE owner_id = :owner AND kind = :kind AND id = :id")
                .param("owner", Owner.LOCAL).param("kind", kind).param("id", id).update() == 1;
    }

    private Row map(java.sql.ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong("id");
        List<Long> docs = jdbc.sql("SELECT gd.document_id FROM generation_document gd "
                        + "JOIN generation g ON g.id = gd.generation_id "
                        + "WHERE g.owner_id = :owner AND gd.generation_id = :g ORDER BY gd.position")
                .param("owner", Owner.LOCAL).param("g", id).query(Long.class).list();
        return new Row(id, rs.getString("kind"), rs.getString("mode"), (Long) rs.getObject("template_id"),
                rs.getString("content_json"), rs.getString("rendered_markdown"), rs.getString("model_mode"),
                rs.getString("model_name"), rs.getInt("dropped_count"),
                rs.getObject("created_at", OffsetDateTime.class), docs);
    }
}
