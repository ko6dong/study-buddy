package app.studybuddy.template;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class TemplateRepository {

    public record Row(long id, TemplateKind kind, String name, String content, OffsetDateTime createdAt) {
    }

    private final JdbcClient jdbc;

    public TemplateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(TemplateKind kind, String name, String content, OffsetDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO template (owner_id, kind, name, content, created_at) VALUES (:owner, :kind, :name, :content, :now)")
                .param("owner", Owner.LOCAL).param("kind", kind.name()).param("name", name)
                .param("content", content).param("now", now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public Optional<Row> find(long id) {
        return jdbc.sql("SELECT id, kind, name, content, created_at FROM template WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("id", id)
                .query(TemplateRepository::map).optional();
    }

    public List<Row> list(TemplateKind kind, int page, int size) {
        return jdbc.sql("SELECT id, kind, name, content, created_at FROM template WHERE owner_id = :owner "
                        + "AND (CAST(:kind AS VARCHAR) IS NULL OR kind = :kind) ORDER BY kind, name, id LIMIT :limit OFFSET :offset")
                .param("owner", Owner.LOCAL).param("kind", kind == null ? null : kind.name())
                .param("limit", size).param("offset", (long) page * size)
                .query(TemplateRepository::map).list();
    }

    public long count(TemplateKind kind) {
        return jdbc.sql("SELECT count(*) FROM template WHERE owner_id = :owner AND (CAST(:kind AS VARCHAR) IS NULL OR kind = :kind)")
                .param("owner", Owner.LOCAL).param("kind", kind == null ? null : kind.name())
                .query(Long.class).single();
    }

    public boolean update(long id, String name, String content) {
        return jdbc.sql("UPDATE template SET name = :name, content = :content WHERE owner_id = :owner AND id = :id")
                .param("name", name).param("content", content).param("owner", Owner.LOCAL).param("id", id)
                .update() == 1;
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM template WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("id", id).update() == 1;
    }

    private static Row map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Row(rs.getLong("id"), TemplateKind.valueOf(rs.getString("kind")), rs.getString("name"),
                rs.getString("content"), rs.getObject("created_at", OffsetDateTime.class));
    }
}
