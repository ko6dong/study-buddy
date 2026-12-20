package app.studybuddy.review;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class ReviewRepository {

    public record Row(long id, long questionId, int box, Leitner.Status status, LocalDate dueDate, int wrongCount,
                      OffsetDateTime lastAttemptAt) {

        public Leitner.State state() {
            return new Leitner.State(box, status, dueDate, wrongCount);
        }
    }

    private static final String COLUMNS = "id, question_id, box, status, due_date, wrong_count, last_attempt_at";

    private final JdbcClient jdbc;

    public ReviewRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> findByQuestion(long questionId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM review_item WHERE owner_id = :owner AND question_id = :q")
                .param("owner", Owner.LOCAL).param("q", questionId).query(ReviewRepository::map).optional();
    }

    public long insert(long questionId, Leitner.State s, OffsetDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO review_item (owner_id, question_id, box, status, due_date, wrong_count,
                                                 last_attempt_at, created_at, updated_at)
                        VALUES (:owner, :q, :box, :status, :due, :wrong, :now, :now, :now)
                        """)
                .param("owner", Owner.LOCAL).param("q", questionId).param("box", s.box())
                .param("status", s.status().name()).param("due", s.dueDate()).param("wrong", s.wrongCount())
                .param("now", now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public void update(long id, Leitner.State s, OffsetDateTime now) {
        jdbc.sql("""
                        UPDATE review_item SET box = :box, status = :status, due_date = :due, wrong_count = :wrong,
                                               last_attempt_at = :now, updated_at = :now
                        WHERE owner_id = :owner AND id = :id
                        """)
                .param("owner", Owner.LOCAL).param("box", s.box()).param("status", s.status().name()).param("due", s.dueDate())
                .param("wrong", s.wrongCount()).param("now", now).param("id", id)
                .update();
    }

    public void touch(long id, OffsetDateTime now) {
        jdbc.sql("UPDATE review_item SET last_attempt_at = :now, updated_at = :now WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("now", now).param("id", id).update();
    }

    /** R40: ACTIVE 이고 due ≤ today, due → box → id 오름차순 */
    public List<Row> due(LocalDate today, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM review_item WHERE owner_id = :owner AND status = 'ACTIVE' "
                        + "AND due_date <= :today ORDER BY due_date, box, id LIMIT :limit")
                .param("owner", Owner.LOCAL).param("today", today).param("limit", limit)
                .query(ReviewRepository::map).list();
    }

    public List<Row> list(String status, int page, int size) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM review_item WHERE owner_id = :owner "
                        + "AND (CAST(:status AS VARCHAR) IS NULL OR status = :status) "
                        + "ORDER BY status, due_date NULLS LAST, box, id LIMIT :limit OFFSET :offset")
                .param("owner", Owner.LOCAL).param("status", status)
                .param("limit", size).param("offset", (long) page * size)
                .query(ReviewRepository::map).list();
    }

    public long count(String status) {
        return jdbc.sql("SELECT count(*) FROM review_item WHERE owner_id = :owner "
                        + "AND (CAST(:status AS VARCHAR) IS NULL OR status = :status)")
                .param("owner", Owner.LOCAL).param("status", status).query(Long.class).single();
    }

    static Row map(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getLong("id"), rs.getLong("question_id"), rs.getInt("box"),
                Leitner.Status.valueOf(rs.getString("status")), rs.getObject("due_date", LocalDate.class),
                rs.getInt("wrong_count"), rs.getObject("last_attempt_at", OffsetDateTime.class));
    }
}
