package app.studybuddy.document;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/** document 테이블. 모든 SQL 은 바인드 파라미터만 쓴다. */
@Repository
public class DocumentRepository {

    private static final String COLUMNS = "id, title, original_filename, media_type, size_bytes, content_hash, status, "
            + "failure_code, page_count, chunk_count, created_at, updated_at";

    private final JdbcClient jdbc;

    public DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insertUploaded(String title, String originalFilename, String mediaType, long sizeBytes,
                               String contentHash, OffsetDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO document (owner_id, title, original_filename, media_type, size_bytes, content_hash,
                                              status, created_at, updated_at)
                        VALUES (:owner, :title, :filename, :mediaType, :size, :hash, 'UPLOADED', :now, :now)
                        """)
                .param("owner", Owner.LOCAL).param("title", title).param("filename", originalFilename)
                .param("mediaType", mediaType).param("size", sizeBytes).param("hash", contentHash)
                .param("now", now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public Optional<DocumentRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("id", id)
                .query(DocumentRepository::map).optional();
    }

    public Optional<DocumentRow> findByHash(String hash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE owner_id = :owner AND content_hash = :hash")
                .param("owner", Owner.LOCAL).param("hash", hash)
                .query(DocumentRepository::map).optional();
    }

    public List<DocumentRow> findByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE owner_id = :owner AND id IN (:ids)")
                .param("owner", Owner.LOCAL).param("ids", ids)
                .query(DocumentRepository::map).list();
    }

    public List<DocumentRow> list(String status, int page, int size) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE owner_id = :owner "
                        + "AND (CAST(:status AS VARCHAR) IS NULL OR status = :status) "
                        + "ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("owner", Owner.LOCAL).param("status", status)
                .param("limit", size).param("offset", (long) page * size)
                .query(DocumentRepository::map).list();
    }

    public long count(String status) {
        return jdbc.sql("SELECT count(*) FROM document WHERE owner_id = :owner "
                        + "AND (CAST(:status AS VARCHAR) IS NULL OR status = :status)")
                .param("owner", Owner.LOCAL).param("status", status)
                .query(Long.class).single();
    }

    /** UPLOADED → PROCESSING. 다른 상태면 바꾸지 않는다. */
    public boolean markProcessing(long id, OffsetDateTime now) {
        return jdbc.sql("UPDATE document SET status = 'PROCESSING', updated_at = :now "
                        + "WHERE owner_id = :owner AND id = :id AND status = 'UPLOADED'")
                .param("now", now).param("owner", Owner.LOCAL).param("id", id)
                .update() == 1;
    }

    /** 처리 중 생존 신호 (오래 걸리는 임베딩 중에 다른 프로세스가 끊긴 자료로 오인하지 않게). */
    public void touch(long id, OffsetDateTime now) {
        jdbc.sql("UPDATE document SET updated_at = :now WHERE owner_id = :owner AND id = :id AND status = 'PROCESSING'")
                .param("now", now).param("owner", Owner.LOCAL).param("id", id).update();
    }

    /** 이 프로세스가 맡은 자료(대기 중 UPLOADED 포함)의 생존 신호. */
    public int touchAll(List<Long> ids, OffsetDateTime now) {
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.sql("UPDATE document SET updated_at = :now WHERE owner_id = :owner AND id IN (:ids) "
                        + "AND status IN ('UPLOADED', 'PROCESSING')")
                .param("now", now).param("owner", Owner.LOCAL).param("ids", ids).update();
    }

    public boolean markReady(long id, Integer pageCount, int chunkCount, OffsetDateTime now) {
        return jdbc.sql("UPDATE document SET status = 'READY', failure_code = NULL, page_count = :pages, "
                        + "chunk_count = :chunks, updated_at = :now "
                        + "WHERE owner_id = :owner AND id = :id AND status = 'PROCESSING'")
                .param("pages", pageCount).param("chunks", chunkCount).param("now", now)
                .param("owner", Owner.LOCAL).param("id", id)
                .update() == 1;
    }

    public void markFailed(long id, FailureCode code, Integer pageCount, OffsetDateTime now) {
        jdbc.sql("UPDATE document SET status = 'FAILED', failure_code = :code, page_count = :pages, "
                        + "chunk_count = NULL, updated_at = :now "
                        + "WHERE owner_id = :owner AND id = :id AND status IN ('UPLOADED', 'PROCESSING')")
                .param("code", code.name()).param("pages", pageCount).param("now", now)
                .param("owner", Owner.LOCAL).param("id", id)
                .update();
    }

    /**
     * 생존 신호(updated_at)가 threshold 전에 끊긴 UPLOADED/PROCESSING 자료를 FAILED 로 (4.1, Q6).
     * {@code excludeIds}(이 프로세스가 지금 맡은 자료)는 건너뛴다.
     */
    public int failStale(OffsetDateTime threshold, OffsetDateTime now, List<Long> excludeIds) {
        String sql = "UPDATE document SET status = 'FAILED', failure_code = 'TEXT_EXTRACTION_FAILED', updated_at = :now "
                + "WHERE owner_id = :owner AND status IN ('UPLOADED', 'PROCESSING') AND updated_at < :threshold"
                + (excludeIds.isEmpty() ? "" : " AND id NOT IN (:exclude)");
        JdbcClient.StatementSpec spec = jdbc.sql(sql)
                .param("now", now).param("owner", Owner.LOCAL).param("threshold", threshold);
        if (!excludeIds.isEmpty()) {
            spec = spec.param("exclude", excludeIds);
        }
        return spec.update();
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM document WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("id", id)
                .update() == 1;
    }

    static DocumentRow map(ResultSet rs, int i) throws SQLException {
        return new DocumentRow(
                rs.getLong("id"), rs.getString("title"), rs.getString("original_filename"),
                rs.getString("media_type"), rs.getLong("size_bytes"), rs.getString("content_hash"),
                DocumentStatus.valueOf(rs.getString("status")), rs.getString("failure_code"),
                (Integer) rs.getObject("page_count"), (Integer) rs.getObject("chunk_count"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }
}
