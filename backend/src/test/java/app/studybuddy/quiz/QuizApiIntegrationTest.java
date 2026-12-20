package app.studybuddy.quiz;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import app.studybuddy.ai.TaskKind;
import app.studybuddy.ai.Tasks;
import app.studybuddy.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

class QuizApiIntegrationTest extends IntegrationTestBase {

    /** 섹션마다 청크 하나가 되는 Markdown. 첫 문장의 가장 긴 어절은 "프로세스{i}". */
    static String sectionsDoc(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= n; i++) {
            sb.append("# 주제 ").append(i).append('\n')
                    .append("주제").append(i).append(" 개념은 프로세스").append(i).append(" 자원을 나눠 쓰는 방법이다. 덧붙임 문장.\n\n");
        }
        return sb.toString();
    }

    private long doc(int sections) throws Exception {
        return uploadReady("topics-" + sections + ".md", sectionsDoc(sections));
    }

    private Res quiz(long docId, String types, int count, String extra) throws Exception {
        return postJson("/api/quizzes", "{\"documentIds\":[" + docId + "],\"types\":[" + types + "],\"difficulty\":\"NORMAL\",\"count\":"
                + count + (extra == null ? "" : "," + extra) + "}");
    }

    private Res attempt(long questionId, String answer) throws Exception {
        return postJson("/api/questions/" + questionId + "/attempts", "{\"answer\":" + answer + "}");
    }

    private JsonNode storedAnswer(long questionId) {
        return json.readTree(jdbc.queryForObject("SELECT answer::text FROM question WHERE id = ?", String.class, questionId));
    }

    private long quizRows() {
        return jdbc.queryForObject("SELECT count(*) FROM quiz", Long.class);
    }

    /** 객관식 정답/오답 제출 */
    private Res answerChoice(long qid, boolean correct) throws Exception {
        int idx = storedAnswer(qid).get("correctIndex").asInt();
        return attempt(qid, "{\"selectedIndex\":" + (correct ? idx : (idx + 1) % 4) + "}");
    }

    private long firstQuestion(Res quiz) {
        return quiz.body().get("questions").get(0).get("id").asLong();
    }

    @Test
    void ac42_requestValidation() throws Exception {
        long id = doc(3);
        assertThat(quiz(id, "\"SHORT_ANSWER\"", 0, null).code()).isEqualTo("VALIDATION_FAILED");
        assertThat(quiz(id, "\"SHORT_ANSWER\"", 21, null).code()).isEqualTo("VALIDATION_FAILED");
        assertThat(quiz(id, "", 1, null).code()).isEqualTo("VALIDATION_FAILED");
        assertThat(quiz(id, "\"SHORT_ANSWER\",\"SHORT_ANSWER\"", 1, null).code()).isEqualTo("VALIDATION_FAILED");
        assertThat(postJson("/api/quizzes", "{\"documentIds\":[" + id + "],\"types\":[\"SHORT_ANSWER\"],\"difficulty\":\"VERY_HARD\",\"count\":1}").code())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(quiz(id, "\"SHORT_ANSWER\"", 1, "\"topic\":\"   \"").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(quiz(id, "\"SHORT_ANSWER\"", 1, null).status()).isEqualTo(201);
        assertThat(quiz(id, "\"SHORT_ANSWER\"", 20, null).status()).isEqualTo(201);
    }

    @Test
    void ac43_typeAllocationAndSeq() throws Exception {
        Res r = quiz(doc(6), "\"MULTIPLE_CHOICE\",\"SHORT_ANSWER\"", 5, null);
        assertThat(r.status()).isEqualTo(201);
        JsonNode qs = r.body().get("questions");
        assertThat(qs).hasSize(5);
        long mc = 0;
        for (int i = 0; i < 5; i++) {
            assertThat(qs.get(i).get("seq").asInt()).isEqualTo(i + 1);
            if (qs.get(i).get("type").asString().equals("MULTIPLE_CHOICE")) {
                mc++;
                assertThat(qs.get(i).get("options")).hasSize(4);
            }
        }
        assertThat(mc).isEqualTo(3);
        assertThat(r.body().get("createdCount").asInt()).isEqualTo(5);
        assertThat(r.body().get("modelMode").asString()).isEqualTo("FAKE");
        assertThat(r.body().get("discardReasons").propertyNames()).containsExactly("STRUCTURE", "CITATION", "NOT_SUPPORTED", "DUPLICATE");
    }

    @Test
    void ac44_topicNotInSource() throws Exception {
        long id = doc(3);
        Res r = quiz(id, "\"SHORT_ANSWER\"", 3, "\"topic\":\"양자역학\"");
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.code()).isEqualTo("NOT_IN_SOURCE");
        assertThat(model.requests()).isEmpty();
        assertThat(quizRows()).isZero();
    }

    @Test
    void r24_topicSelectsSearchedChunks() throws Exception {
        long id = doc(3);
        Res r = quiz(id, "\"SHORT_ANSWER\"", 1, "\"topic\":\"주제2 개념은 프로세스2\"");
        assertThat(r.status()).isEqualTo(201);
        Tasks.QuizTask task = (Tasks.QuizTask) model.requests().stream().filter(q -> q.kind() == TaskKind.QUIZ)
                .findFirst().orElseThrow().task();
        assertThat(task.chunks().get(0).content()).contains("프로세스2");
    }

    @Test
    void ac45_evenlySpacedChunksWithoutTopic() throws Exception {
        quiz(doc(50), "\"SHORT_ANSWER\"", 1, null);
        Tasks.QuizTask task = (Tasks.QuizTask) model.requests().stream().filter(q -> q.kind() == TaskKind.QUIZ)
                .findFirst().orElseThrow().task();
        List<Integer> seqs = task.chunks().stream().map(c -> c.seq()).toList();
        assertThat(seqs).hasSize(20);
        assertThat(seqs.subList(0, 5)).containsExactly(0, 2, 5, 7, 10);
    }

    @Test
    void ac47_invalidQuoteIsCitationDiscard() throws Exception {
        long id = doc(3);
        AtomicInteger round = new AtomicInteger();
        model.handle(req -> req.kind() == TaskKind.QUIZ && round.getAndIncrement() == 0
                ? "{\"questions\":[{\"type\":\"SHORT_ANSWER\",\"stem\":\"교착상태란?\",\"answer\":\"순환\",\"explanation\":\"e\","
                + "\"citations\":[{\"chunkId\":1,\"quote\":\"원문에 없는 인용문입니다\"}]}]}"
                : null);
        Res r = quiz(id, "\"SHORT_ANSWER\"", 1, null);
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("discardReasons").get("CITATION").asInt()).isEqualTo(1);
    }

    @Test
    void ac48_unsupportedAreReplacedInSupplementRound() throws Exception {
        long id = doc(10);
        AtomicInteger verify = new AtomicInteger();
        model.handle(req -> {
            if (req.kind() != TaskKind.VERIFY) {
                return null;
            }
            int n = verify.getAndIncrement();
            if (n == 1 || n == 3) {
                return "{\"verdict\":\"NOT_SUPPORTED\",\"reason\":\"x\"}";
            }
            if (n == 4) {
                return "{\"verdict\":\"AMBIGUOUS\",\"reason\":\"x\"}";
            }
            return "{\"verdict\":\"SUPPORTED\",\"reason\":\"ok\"}";
        });
        Res r = quiz(id, "\"SHORT_ANSWER\"", 5, null);
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("createdCount").asInt()).isEqualTo(5);
        assertThat(r.body().get("discardReasons").get("NOT_SUPPORTED").asInt()).isEqualTo(3);
        assertThat(r.body().get("discardedCount").asInt()).isEqualTo(3);
        assertThat(model.count(TaskKind.QUIZ)).isEqualTo(2);
    }

    @Test
    void ac50_sameStemEveryRoundIsDuplicate() throws Exception {
        long id = doc(3);
        String one = "{\"questions\":[{\"type\":\"SHORT_ANSWER\",\"stem\":\"빈칸: 주제1 개념은 ____ 자원을 나눠 쓰는 방법이다.\","
                + "\"answer\":\"프로세스1\",\"explanation\":\"해설\",\"citations\":[{\"chunkId\":1,\"quote\":\"주제1 개념은 프로세스1\"}]}]}";
        model.handle(req -> req.kind() == TaskKind.QUIZ ? one : null);
        Res r = quiz(id, "\"SHORT_ANSWER\"", 3, null);
        assertThat(r.status()).isEqualTo(201);
        assertThat(model.count(TaskKind.QUIZ)).isEqualTo(3);
        assertThat(r.body().get("createdCount").asInt()).isEqualTo(1);
        assertThat(r.body().get("discardReasons").get("DUPLICATE").asInt()).isEqualTo(2);
    }

    @Test
    void ac51_allUnsupportedGives422() throws Exception {
        long id = doc(10);
        model.handle(req -> req.kind() == TaskKind.VERIFY ? "{\"verdict\":\"NOT_SUPPORTED\",\"reason\":\"x\"}" : null);
        Res r = quiz(id, "\"SHORT_ANSWER\"", 5, null);
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.code()).isEqualTo("NO_VALID_QUESTIONS");
        assertThat(r.body().get("details").get("discardReasons").get("NOT_SUPPORTED").asInt()).isEqualTo(15);
        assertThat(model.count(TaskKind.QUIZ)).isEqualTo(3);
        assertThat(quizRows()).isZero();
    }

    @Test
    void ac52_overflowIsTrimmedNotCounted() throws Exception {
        long id = doc(5);
        model.handle(req -> {
            if (req.kind() != TaskKind.QUIZ) {
                return null;
            }
            Tasks.QuizTask t = (Tasks.QuizTask) req.task();
            Tasks.QuizTask five = new Tasks.QuizTask(t.chunks(), List.of("SHORT_ANSWER", "SHORT_ANSWER", "SHORT_ANSWER",
                    "SHORT_ANSWER", "SHORT_ANSWER"), t.difficulty(), t.topic(), 0);
            return new app.studybuddy.ai.FakeChatGateway().call(app.studybuddy.ai.PromptBuilder.quiz(five));
        });
        Res r = quiz(id, "\"SHORT_ANSWER\"", 3, null);
        assertThat(r.body().get("createdCount").asInt()).isEqualTo(3);
        assertThat(r.body().get("discardedCount").asInt()).isZero();
    }

    @Test
    void ac53_injectedShuffleReversesOptions() throws Exception {
        long id = doc(3);
        shuffler.set(n -> new int[] {3, 2, 1, 0});
        model.handle(req -> req.kind() == TaskKind.QUIZ
                ? "{\"questions\":[{\"type\":\"MULTIPLE_CHOICE\",\"stem\":\"주제1 개념은?\",\"options\":[\"A\",\"B\",\"C\",\"D\"],"
                + "\"correctIndex\":0,\"explanation\":\"e\",\"citations\":[{\"chunkId\":1,\"quote\":\"주제1 개념은 프로세스1\"}]}]}"
                : req.kind() == TaskKind.VERIFY ? "{\"verdict\":\"SUPPORTED\",\"reason\":\"ok\"}" : null);
        Res r = quiz(id, "\"MULTIPLE_CHOICE\"", 1, null);
        long qid = firstQuestion(r);
        assertThat(getJson("/api/questions/" + qid).body().get("options").toString()).isEqualTo("[\"D\",\"C\",\"B\",\"A\"]");
        assertThat(storedAnswer(qid).get("correctIndex").asInt()).isEqualTo(3);
        assertThat(getJson("/api/questions/" + qid).body().get("options")).isEqualTo(getJson("/api/questions/" + qid).body().get("options"));
    }

    @Test
    void ac54_noAnswersLeakBeforeAttempt() throws Exception {
        long id = doc(6);
        Res r = quiz(id, "\"MULTIPLE_CHOICE\",\"SHORT_ANSWER\",\"ESSAY\"", 3, null);
        long qid = firstQuestion(r);
        answerChoice(qid, false);
        clock.setSeoulDate("2026-12-21");
        List<String> bodies = List.of(r.raw(), getJson("/api/quizzes/" + r.body().get("id").asLong()).raw(),
                getJson("/api/questions/" + qid).raw(), getJson("/api/reviews/due").raw(), getJson("/api/quizzes").raw(),
                getJson("/api/reviews").raw());
        for (String b : bodies) {
            assertThat(b).doesNotContain("correctIndex").doesNotContain("acceptedAnswers").doesNotContain("modelAnswer")
                    .doesNotContain("explanation").doesNotContain("citations");
        }
        JsonNode essay = r.body().get("questions").get(2);
        assertThat(essay.get("type").asString()).isEqualTo("ESSAY");
        assertThat(essay.get("rubric")).hasSize(2);
        assertThat(getJson("/api/reviews/due").body().get("items")).hasSize(1);
    }

    @Test
    void ac55_ac63_ac64_choiceGradingAndReviewCreation() throws Exception {
        Res r = quiz(doc(3), "\"MULTIPLE_CHOICE\"", 2, null);
        long q1 = firstQuestion(r);
        long q2 = r.body().get("questions").get(1).get("id").asLong();
        Res ok = answerChoice(q1, true);
        assertThat(ok.status()).isEqualTo(201);
        assertThat(ok.body().get("correct").asBoolean()).isTrue();
        assertThat(ok.body().get("score").asInt()).isEqualTo(1);
        assertThat(ok.body().get("gradedBy").asString()).isEqualTo("RULE");
        assertThat(ok.body().get("review").isNull()).isTrue(); // AC64
        assertThat(ok.body().get("citations").size()).isGreaterThanOrEqualTo(1);
        Res wrong = answerChoice(q2, false);
        assertThat(wrong.body().get("correct").asBoolean()).isFalse();
        assertThat(wrong.body().get("score").asInt()).isZero();
        JsonNode review = wrong.body().get("review"); // AC63
        assertThat(review.get("box").asInt()).isEqualTo(1);
        assertThat(review.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(review.get("dueDate").asString()).isEqualTo("2026-12-21");
        assertThat(review.get("wrongCount").asInt()).isEqualTo(1);
        for (String bad : List.of("{\"selectedIndex\":4}", "{\"selectedIndex\":-1}", "{\"selectedIndex\":null}", "{\"text\":\"1\"}")) {
            Res b = attempt(q1, bad);
            assertThat(b.status()).isEqualTo(400);
            assertThat(b.code()).isEqualTo("INVALID_ANSWER");
        }
        assertThat(postJson("/api/questions/" + q1 + "/attempts", "{}").code()).isEqualTo("INVALID_ANSWER");
        assertThat(attempt(99999, "{\"selectedIndex\":1}").code()).isEqualTo("QUESTION_NOT_FOUND");
        assertThat(getJson("/api/questions/" + q1 + "/attempts").body().get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void ac56_ac57_shortAnswerViaApi() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"SHORT_ANSWER\"", 1, null));
        String answer = storedAnswer(qid).get("text").asString();
        assertThat(attempt(qid, "{\"text\":\" " + answer + ". \"}").body().get("correct").asBoolean()).isTrue();
        assertThat(attempt(qid, "{\"text\":\"...\"}").body().get("correct").asBoolean()).isFalse();
        assertThat(attempt(qid, "{\"text\":\"" + "가".repeat(201) + "\"}").code()).isEqualTo("INVALID_ANSWER");
    }

    @Test
    void ac58_blankEssayIsRuleZeroWithoutModel() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"ESSAY\"", 1, null));
        model.reset();
        Res r = attempt(qid, "{\"text\":\"   \"}");
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("score").asInt()).isZero();
        assertThat(r.body().get("maxScore").asInt()).isEqualTo(10);
        assertThat(r.body().get("correct").asBoolean()).isFalse();
        assertThat(r.body().get("gradedBy").asString()).isEqualTo("RULE");
        assertThat(r.body().get("criteria").get(0).get("feedback").asString()).isEqualTo("답안이 비어 있습니다.");
        assertThat(model.count(TaskKind.GRADE)).isZero();
    }

    @Test
    void ac59_modelGradingThresholdAndInvalidScores() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"ESSAY\"", 1, null));
        model.handle(req -> req.kind() == TaskKind.GRADE
                ? "{\"criteria\":[{\"score\":4,\"feedback\":\"좋음\"},{\"score\":2,\"feedback\":\"보통\"}]}" : null);
        Res six = attempt(qid, "{\"text\":\"답안\"}");
        assertThat(six.body().get("score").asInt()).isEqualTo(6);
        assertThat(six.body().get("correct").asBoolean()).isTrue();
        assertThat(six.body().get("correctAnswer").get("modelAnswer").asString()).isNotBlank();
        model.handle(req -> req.kind() == TaskKind.GRADE
                ? "{\"criteria\":[{\"score\":3,\"feedback\":\"a\"},{\"score\":2,\"feedback\":\"b\"}]}" : null);
        Res five = attempt(qid, "{\"text\":\"답안\"}");
        assertThat(five.body().get("score").asInt()).isEqualTo(5);
        assertThat(five.body().get("correct").asBoolean()).isFalse();
        long attemptsBefore = jdbc.queryForObject("SELECT count(*) FROM attempt", Long.class);
        String reviewBefore = jdbc.queryForObject("SELECT box || ':' || wrong_count FROM review_item", String.class);
        model.reset();
        model.handle(req -> req.kind() == TaskKind.GRADE
                ? "{\"criteria\":[{\"score\":7,\"feedback\":\"a\"},{\"score\":2,\"feedback\":\"b\"}]}" : null);
        Res bad = attempt(qid, "{\"text\":\"답안\"}");
        assertThat(bad.status()).isEqualTo(502);
        assertThat(bad.code()).isEqualTo("MODEL_OUTPUT_INVALID");
        assertThat(model.count(TaskKind.GRADE)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt", Long.class)).isEqualTo(attemptsBefore);
        assertThat(jdbc.queryForObject("SELECT box || ':' || wrong_count FROM review_item", String.class)).isEqualTo(reviewBefore);
    }

    @Test
    void ac60_ac61_fakeEssayGradingAndLength() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"ESSAY\"", 1, null));
        String modelAnswer = storedAnswer(qid).get("modelAnswer").asString();
        Res r = attempt(qid, json.writeValueAsString(java.util.Map.of("text", modelAnswer)));
        assertThat(r.body().get("gradedBy").asString()).isEqualTo("FAKE");
        assertThat(r.body().get("score").asInt()).isEqualTo(10);
        assertThat(attempt(qid, "{\"text\":\"" + "가".repeat(5000) + "\"}").status()).isEqualTo(201);
        assertThat(attempt(qid, "{\"text\":\"" + "가".repeat(5001) + "\"}").code()).isEqualTo("INVALID_ANSWER");
    }

    @Test
    void ac65_ac66_ac67_leitnerThroughApi() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"MULTIPLE_CHOICE\"", 1, null));
        answerChoice(qid, false); // 2026-12-20 오답 → box1 due 12-21
        String[][] steps = {{"2026-12-21", "2", "2026-12-24"}, {"2026-12-24", "3", "2026-12-31"},
                {"2026-12-31", "4", "2027-01-14"}, {"2027-01-14", "5", "2027-02-13"}};
        for (String[] s : steps) {
            clock.setSeoulDate(s[0]);
            JsonNode review = answerChoice(qid, true).body().get("review");
            assertThat(review.get("box").asInt()).isEqualTo(Integer.parseInt(s[1]));
            assertThat(review.get("dueDate").asString()).isEqualTo(s[2]);
        }
        // AC66 형태: 기한 전 정답은 변화 없음, is_review=false
        clock.setSeoulDate("2027-02-01");
        JsonNode early = answerChoice(qid, true).body().get("review");
        assertThat(early.get("box").asInt()).isEqualTo(5);
        assertThat(early.get("dueDate").asString()).isEqualTo("2027-02-13");
        assertThat(jdbc.queryForObject("SELECT is_review FROM attempt ORDER BY id DESC LIMIT 1", Boolean.class)).isFalse();
        clock.setSeoulDate("2027-02-13");
        JsonNode mastered = answerChoice(qid, true).body().get("review");
        assertThat(mastered.get("status").asString()).isEqualTo("MASTERED");
        assertThat(mastered.get("dueDate").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT is_review FROM attempt ORDER BY id DESC LIMIT 1", Boolean.class)).isTrue();
        // AC68: MASTERED 에서 오답 → box1
        clock.setSeoulDate("2027-03-01");
        JsonNode reset = answerChoice(qid, false).body().get("review");
        assertThat(reset.get("box").asInt()).isEqualTo(1);
        assertThat(reset.get("dueDate").asString()).isEqualTo("2027-03-02");
        assertThat(reset.get("wrongCount").asInt()).isEqualTo(2);
        assertThat(getJson("/api/reviews?status=ACTIVE").body().get("totalElements").asLong()).isEqualTo(1);
        assertThat(getJson("/api/reviews?status=WRONG").code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void ac69_dueOrderingAndLimit() throws Exception {
        Res r = quiz(doc(6), "\"SHORT_ANSWER\"", 5, null);
        long[] q = new long[5];
        for (int i = 0; i < 5; i++) {
            q[i] = r.body().get("questions").get(i).get("id").asLong();
        }
        String insert = "INSERT INTO review_item (id, question_id, box, status, due_date, wrong_count, last_attempt_at, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, CAST(? AS DATE), 1, now(), now(), now())";
        jdbc.update(insert, 5, q[0], 2, "ACTIVE", "2026-12-19");   // a
        jdbc.update(insert, 9, q[1], 1, "ACTIVE", "2026-12-20");   // b
        jdbc.update(insert, 4, q[2], 1, "ACTIVE", "2026-12-20");   // c
        jdbc.update(insert, 6, q[3], 1, "ACTIVE", "2026-12-21");   // d
        jdbc.update(insert, 7, q[4], 5, "MASTERED", null);          // e
        JsonNode due = getJson("/api/reviews/due").body();
        assertThat(due.get("date").asString()).isEqualTo("2026-12-20");
        List<Long> order = new ArrayList<>();
        due.get("items").forEach(i -> order.add(i.get("reviewItemId").asLong()));
        assertThat(order).containsExactly(5L, 4L, 9L);
        List<Long> two = new ArrayList<>();
        getJson("/api/reviews/due?limit=2").body().get("items").forEach(i -> two.add(i.get("reviewItemId").asLong()));
        assertThat(two).containsExactly(5L, 4L);
        assertThat(getJson("/api/reviews/due?limit=0").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(getJson("/api/reviews/due?limit=101").code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void ac70_wrongAnswerJustAfterSeoulMidnight() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"MULTIPLE_CHOICE\"", 1, null));
        clock.set(Instant.parse("2026-12-20T15:30:00Z"));
        assertThat(answerChoice(qid, false).body().get("review").get("dueDate").asString()).isEqualTo("2026-12-22");
    }

    @Test
    void ac71_concurrentWrongAttempts() throws Exception {
        long qid = firstQuestion(quiz(doc(3), "\"MULTIPLE_CHOICE\"", 1, null));
        int wrongIdx = (storedAnswer(qid).get("correctIndex").asInt() + 1) % 4;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                tasks.add(() -> attempt(qid, "{\"selectedIndex\":" + wrongIdx + "}").status());
            }
            for (Future<Integer> f : pool.invokeAll(tasks)) {
                assertThat(f.get()).isEqualTo(201);
            }
        } finally {
            pool.shutdown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_item", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT wrong_count FROM review_item", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt", Long.class)).isEqualTo(2);
    }

    @Test
    void quizDeleteCascades() throws Exception {
        Res r = quiz(doc(3), "\"MULTIPLE_CHOICE\"", 1, null);
        answerChoice(firstQuestion(r), false);
        long quizId = r.body().get("id").asLong();
        assertThat(perform(delete("/api/quizzes/" + quizId)).status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM question", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_item", Long.class)).isZero();
        assertThat(getJson("/api/quizzes/" + quizId).code()).isEqualTo("QUIZ_NOT_FOUND");
    }
}
