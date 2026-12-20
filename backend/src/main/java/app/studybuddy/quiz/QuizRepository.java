package app.studybuddy.quiz;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import app.studybuddy.common.Owner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** quiz, quiz_document, question, attempt 테이블. */
@Repository
public class QuizRepository {

    public record QuizRow(long id, String difficulty, List<String> types, String topic, int requestedCount,
                          int createdCount, int discardedCount, String discardReasonsJson, String modelMode,
                          String modelName, OffsetDateTime createdAt, List<Long> documentIds) {
    }

    public record QuestionRow(long id, long quizId, int seq, String type, String difficulty, String stem,
                              String optionsJson, String answerJson, String rubricJson, String explanation,
                              String citationsJson, OffsetDateTime createdAt) {
    }

    public record NewQuestion(int seq, String type, String difficulty, String stem, String stemNormalized,
                              String optionsJson, String answerJson, String rubricJson, String explanation,
                              String citationsJson) {
    }

    public record AttemptRow(long id, long questionId, String answerJson, boolean correct, int score, int maxScore,
                             String gradedBy, String criteriaJson, boolean isReview, OffsetDateTime createdAt) {
    }

    /** question(별칭 q) 컬럼. 조회는 항상 quiz(별칭 z)와 JOIN 해 owner_id 조건을 붙인다 (R42). */
    private static final String QUESTION_COLUMNS = "q.id, q.quiz_id, q.seq, q.type, q.difficulty, q.stem, "
            + "q.options::text AS options, q.answer::text AS answer, q.rubric::text AS rubric, q.explanation, "
            + "q.citations::text AS citations, q.created_at";
    private static final String QUESTION_FROM = " FROM question q JOIN quiz z ON z.id = q.quiz_id WHERE z.owner_id = :owner";

    private final JdbcClient jdbc;

    public QuizRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long insertQuiz(String difficulty, List<String> types, String topic, int requested, int created,
                           int discarded, String discardReasonsJson, String modelMode, String modelName,
                           OffsetDateTime now, List<Long> documentIds, List<NewQuestion> questions) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO quiz (owner_id, difficulty, types, topic, requested_count, created_count,
                                          discarded_count, discard_reasons, model_mode, model_name, created_at)
                        VALUES (:owner, :difficulty, string_to_array(:types, ',')::varchar(20)[], :topic, :requested,
                                :created, :discarded, CAST(:reasons AS jsonb), :modelMode, :modelName, :now)
                        """)
                .param("owner", Owner.LOCAL).param("difficulty", difficulty).param("types", String.join(",", types))
                .param("topic", topic).param("requested", requested).param("created", created)
                .param("discarded", discarded).param("reasons", discardReasonsJson).param("modelMode", modelMode)
                .param("modelName", modelName).param("now", now)
                .update(keys, "id");
        long quizId = keys.getKey().longValue();
        for (int i = 0; i < documentIds.size(); i++) {
            jdbc.sql("INSERT INTO quiz_document (quiz_id, document_id, position) VALUES (:q, :d, :p)")
                    .param("q", quizId).param("d", documentIds.get(i)).param("p", i).update();
        }
        for (NewQuestion q : questions) {
            jdbc.sql("""
                            INSERT INTO question (quiz_id, seq, type, difficulty, stem, stem_normalized, options, answer,
                                                  rubric, explanation, citations, created_at)
                            VALUES (:quiz, :seq, :type, :difficulty, :stem, :norm, CAST(:options AS jsonb),
                                    CAST(:answer AS jsonb), CAST(:rubric AS jsonb), :explanation,
                                    CAST(:citations AS jsonb), :now)
                            """)
                    .param("quiz", quizId).param("seq", q.seq()).param("type", q.type())
                    .param("difficulty", q.difficulty()).param("stem", q.stem()).param("norm", q.stemNormalized())
                    .param("options", q.optionsJson()).param("answer", q.answerJson()).param("rubric", q.rubricJson())
                    .param("explanation", q.explanation()).param("citations", q.citationsJson()).param("now", now)
                    .update();
        }
        return quizId;
    }

    public Optional<QuizRow> findQuiz(long id) {
        return jdbc.sql("""
                        SELECT id, difficulty, array_to_string(types, ',') AS types, topic, requested_count,
                               created_count, discarded_count, discard_reasons::text AS discard_reasons, model_mode,
                               model_name, created_at
                        FROM quiz WHERE owner_id = :owner AND id = :id
                        """)
                .param("owner", Owner.LOCAL).param("id", id)
                .query(this::mapQuiz).optional();
    }

    public List<QuizRow> listQuizzes(int page, int size) {
        return jdbc.sql("""
                        SELECT id, difficulty, array_to_string(types, ',') AS types, topic, requested_count,
                               created_count, discarded_count, discard_reasons::text AS discard_reasons, model_mode,
                               model_name, created_at
                        FROM quiz WHERE owner_id = :owner ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("owner", Owner.LOCAL).param("limit", size).param("offset", (long) page * size)
                .query(this::mapQuiz).list();
    }

    public long countQuizzes() {
        return jdbc.sql("SELECT count(*) FROM quiz WHERE owner_id = :owner").param("owner", Owner.LOCAL)
                .query(Long.class).single();
    }

    public boolean deleteQuiz(long id) {
        return jdbc.sql("DELETE FROM quiz WHERE owner_id = :owner AND id = :id")
                .param("owner", Owner.LOCAL).param("id", id).update() == 1;
    }

    public List<QuestionRow> questionsOf(long quizId) {
        return jdbc.sql("SELECT " + QUESTION_COLUMNS + QUESTION_FROM + " AND q.quiz_id = :quiz ORDER BY q.seq")
                .param("owner", Owner.LOCAL).param("quiz", quizId).query(QuizRepository::mapQuestion).list();
    }

    public Optional<QuestionRow> findQuestion(long id) {
        return jdbc.sql("SELECT " + QUESTION_COLUMNS + QUESTION_FROM + " AND q.id = :id")
                .param("owner", Owner.LOCAL).param("id", id)
                .query(QuizRepository::mapQuestion).optional();
    }

    public List<QuestionRow> findQuestions(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + QUESTION_COLUMNS + QUESTION_FROM + " AND q.id IN (:ids)")
                .param("owner", Owner.LOCAL).param("ids", ids).query(QuizRepository::mapQuestion).list();
    }

    /** 같은 문제의 풀이를 순서대로 처리하기 위한 잠금 (R41). 트랜잭션 안에서 호출. */
    public boolean lockQuestion(long id) {
        return jdbc.sql("SELECT q.id" + QUESTION_FROM + " AND q.id = :id FOR UPDATE OF q")
                .param("owner", Owner.LOCAL).param("id", id).query(Long.class).optional().isPresent();
    }

    public long insertAttempt(long questionId, String answerJson, boolean correct, int score, int maxScore,
                              String gradedBy, String criteriaJson, boolean isReview, OffsetDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO attempt (question_id, answer, correct, score, max_score, graded_by, criteria,
                                             is_review, created_at)
                        VALUES (:q, CAST(:answer AS jsonb), :correct, :score, :max, :gradedBy, CAST(:criteria AS jsonb),
                                :review, :now)
                        """)
                .param("q", questionId).param("answer", answerJson).param("correct", correct).param("score", score)
                .param("max", maxScore).param("gradedBy", gradedBy).param("criteria", criteriaJson)
                .param("review", isReview).param("now", now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public List<AttemptRow> attempts(long questionId, int page, int size) {
        return jdbc.sql("""
                        SELECT a.id, a.question_id, a.answer::text AS answer, a.correct, a.score, a.max_score,
                               a.graded_by, a.criteria::text AS criteria, a.is_review, a.created_at
                        FROM attempt a JOIN question q ON q.id = a.question_id JOIN quiz z ON z.id = q.quiz_id
                        WHERE z.owner_id = :owner AND a.question_id = :q
                        ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("owner", Owner.LOCAL).param("q", questionId).param("limit", size).param("offset", (long) page * size)
                .query((rs, i) -> new AttemptRow(rs.getLong("id"), rs.getLong("question_id"), rs.getString("answer"),
                        rs.getBoolean("correct"), rs.getInt("score"), rs.getInt("max_score"),
                        rs.getString("graded_by"), rs.getString("criteria"), rs.getBoolean("is_review"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    public long countAttempts(long questionId) {
        return jdbc.sql("SELECT count(*) FROM attempt a JOIN question q ON q.id = a.question_id "
                        + "JOIN quiz z ON z.id = q.quiz_id WHERE z.owner_id = :owner AND a.question_id = :q")
                .param("owner", Owner.LOCAL).param("q", questionId)
                .query(Long.class).single();
    }

    private QuizRow mapQuiz(ResultSet rs, int i) throws SQLException {
        long id = rs.getLong("id");
        List<Long> docs = jdbc.sql("SELECT qd.document_id FROM quiz_document qd JOIN quiz z ON z.id = qd.quiz_id "
                        + "WHERE z.owner_id = :owner AND qd.quiz_id = :q ORDER BY qd.position")
                .param("owner", Owner.LOCAL).param("q", id).query(Long.class).list();
        return new QuizRow(id, rs.getString("difficulty"), Arrays.asList(rs.getString("types").split(",")),
                rs.getString("topic"), rs.getInt("requested_count"), rs.getInt("created_count"),
                rs.getInt("discarded_count"), rs.getString("discard_reasons"), rs.getString("model_mode"),
                rs.getString("model_name"), rs.getObject("created_at", OffsetDateTime.class), docs);
    }

    static QuestionRow mapQuestion(ResultSet rs, int i) throws SQLException {
        return new QuestionRow(rs.getLong("id"), rs.getLong("quiz_id"), rs.getInt("seq"), rs.getString("type"),
                rs.getString("difficulty"), rs.getString("stem"), rs.getString("options"), rs.getString("answer"),
                rs.getString("rubric"), rs.getString("explanation"), rs.getString("citations"),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
