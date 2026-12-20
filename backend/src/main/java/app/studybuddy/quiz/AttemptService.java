package app.studybuddy.quiz;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import app.studybuddy.ai.JsonOutput;
import app.studybuddy.ai.ModelInvoker;
import app.studybuddy.ai.ModelMode;
import app.studybuddy.ai.ModelOutputException;
import app.studybuddy.ai.PromptBuilder;
import app.studybuddy.ai.Tasks;
import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TextNormalizer;
import app.studybuddy.common.TimeSource;
import app.studybuddy.document.ChunkRepository;
import app.studybuddy.document.ChunkRow;
import app.studybuddy.generation.Citation;
import app.studybuddy.quiz.QuizModels.AttemptRecord;
import app.studybuddy.quiz.QuizModels.AttemptResponse;
import app.studybuddy.quiz.QuizModels.CorrectAnswer;
import app.studybuddy.quiz.QuizModels.CriterionScore;
import app.studybuddy.quiz.QuizModels.ReviewView;
import app.studybuddy.quiz.QuizModels.RubricItem;
import app.studybuddy.review.Leitner;
import app.studybuddy.review.ReviewRepository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 풀이 제출·채점 (R32~R35)과 복습 상태 갱신 (R38~R41). */
@Service
public class AttemptService {

    static final String EMPTY_FEEDBACK = "답안이 비어 있습니다.";

    private final QuizRepository quizzes;
    private final ReviewRepository reviews;
    private final ChunkRepository chunks;
    private final ModelInvoker model;
    private final TransactionTemplate tx;
    private final TimeSource time;
    private final ObjectMapper json;

    public AttemptService(QuizRepository quizzes, ReviewRepository reviews, ChunkRepository chunks, ModelInvoker model,
                          TransactionTemplate tx, TimeSource time, ObjectMapper json) {
        this.quizzes = quizzes;
        this.reviews = reviews;
        this.chunks = chunks;
        this.model = model;
        this.tx = tx;
        this.time = time;
        this.json = json;
    }

    record Grade(boolean correct, int score, int maxScore, String gradedBy, List<CriterionScore> criteria) {
    }

    /** @param body 요청 본문 전체 {"answer": {...}} */
    public AttemptResponse submit(long questionId, JsonNode body) {
        QuizRepository.QuestionRow q = quizzes.findQuestion(questionId)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.QUESTION_NOT_FOUND, "문제", questionId));
        JsonNode answer = body == null ? null : body.get("answer");
        if (answer == null || !answer.isObject()) {
            throw invalid("answer 객체가 필요합니다.");
        }
        JsonNode stored = json.readTree(q.answerJson());
        QuestionType type = QuestionType.valueOf(q.type());
        // 채점(모델 호출 포함)은 잠금 밖에서 한다. 실패하면 아무것도 바꾸지 않는다 (R35).
        Grade grade = switch (type) {
            case MULTIPLE_CHOICE -> gradeChoice(answer, stored);
            case SHORT_ANSWER -> gradeShort(answer, stored);
            case ESSAY -> gradeEssay(answer, stored, q);
        };
        String answerJson = json.writeValueAsString(answer);
        String criteriaJson = grade.criteria() == null ? null : json.writeValueAsString(grade.criteria());

        record Saved(long attemptId, java.time.OffsetDateTime at, Optional<ReviewView> review) {
        }
        Saved saved = tx.execute(status -> {
            // R41: 같은 문제의 풀이는 문제 행을 잠근 뒤 순서대로 처리한다.
            quizzes.lockQuestion(questionId);
            var now = time.now();
            var today = time.today();
            Optional<ReviewRepository.Row> existing = reviews.findByQuestion(questionId);
            Optional<Leitner.State> before = existing.map(ReviewRepository.Row::state);
            boolean isReview = Leitner.isDue(before, today);
            Optional<Leitner.State> after = Leitner.apply(before, grade.correct(), today);
            Optional<ReviewView> view = Optional.empty();
            if (after.isPresent()) {
                long reviewId;
                if (existing.isPresent()) {
                    reviewId = existing.get().id();
                    if (after.get().equals(before.get())) {
                        reviews.touch(reviewId, now);
                    } else {
                        reviews.update(reviewId, after.get(), now);
                    }
                } else {
                    reviewId = reviews.insert(questionId, after.get(), now);
                }
                Leitner.State s = after.get();
                view = Optional.of(new ReviewView(reviewId, s.status().name(), s.box(), s.dueDate(), s.wrongCount()));
            }
            long attemptId = quizzes.insertAttempt(questionId, answerJson, grade.correct(), grade.score(),
                    grade.maxScore(), grade.gradedBy(), criteriaJson, isReview, now);
            return new Saved(attemptId, now, view);
        });

        List<Citation> citations = json.readValue(q.citationsJson(), new TypeReference<List<Citation>>() {
        });
        return new AttemptResponse(saved.attemptId(), questionId, q.type(), grade.correct(), grade.score(),
                grade.maxScore(), grade.gradedBy(), correctAnswer(type, stored), q.explanation(), citations,
                grade.criteria(), saved.review().orElse(null), saved.at());
    }

    /** R32 */
    static Grade gradeChoice(JsonNode answer, JsonNode stored) {
        JsonNode sel = answer.get("selectedIndex");
        if (sel == null || !sel.isIntegralNumber() || !sel.canConvertToInt() || sel.intValue() < 0 || sel.intValue() > 3) {
            throw invalid("객관식 답안은 selectedIndex(0~3 정수)여야 합니다.");
        }
        boolean correct = sel.intValue() == stored.get("correctIndex").intValue();
        return new Grade(correct, correct ? 1 : 0, 1, "RULE", null);
    }

    /** R33 */
    static Grade gradeShort(JsonNode answer, JsonNode stored) {
        String text = textAnswer(answer, 200, "단답 답안은 text(200자 이하 문자열)여야 합니다.");
        String norm = TextNormalizer.answer(text);
        boolean correct = false;
        if (!norm.isEmpty()) {
            List<String> accepted = new ArrayList<>();
            accepted.add(stored.get("text").stringValue());
            JsonNode acc = stored.get("acceptedAnswers");
            if (acc != null && acc.isArray()) {
                acc.forEach(a -> accepted.add(a.stringValue()));
            }
            correct = accepted.stream().anyMatch(a -> TextNormalizer.answer(a).equals(norm));
        }
        return new Grade(correct, correct ? 1 : 0, 1, "RULE", null);
    }

    /** R34 */
    private Grade gradeEssay(JsonNode answer, JsonNode stored, QuizRepository.QuestionRow q) {
        String text = textAnswer(answer, 5000, "서술형 답안은 text(5,000자 이하 문자열)여야 합니다.");
        List<RubricItem> rubric = json.readValue(q.rubricJson(), new TypeReference<List<RubricItem>>() {
        });
        if (text.isBlank()) {
            List<CriterionScore> zero = rubric.stream()
                    .map(r -> new CriterionScore(r.criterion(), r.points(), 0, EMPTY_FEEDBACK)).toList();
            return new Grade(false, 0, 10, "RULE", zero);
        }
        List<Citation> citations = json.readValue(q.citationsJson(), new TypeReference<List<Citation>>() {
        });
        // 근거 청크 원문 (자료가 지워졌으면 인용문 스냅숏으로 대신한다)
        List<ChunkRow> sources = new ArrayList<>();
        for (Citation c : citations) {
            sources.add(chunks.findById(c.chunkId()).orElse(new ChunkRow(c.chunkId(), c.documentId(),
                    c.documentTitle(), 0, c.page(), c.headingPath(), c.quote(), c.quote().length(), 0, "", null)));
        }
        String modelAnswer = stored.get("modelAnswer").stringValue();
        Tasks.GradeTask task = new Tasks.GradeTask(q.stem(),
                rubric.stream().map(r -> new Tasks.RubricItem(r.criterion(), r.points())).toList(),
                modelAnswer, text, sources);
        List<CriterionScore> scores = model.invoke(PromptBuilder.grade(task), raw -> parseGrade(raw, rubric));
        int total = scores.stream().mapToInt(CriterionScore::score).sum();
        String gradedBy = model.mode() == ModelMode.FAKE ? "FAKE" : "MODEL";
        return new Grade(total >= 6, total, 10, gradedBy, scores);
    }

    /** 채점 출력 검증. 기준 수·순서가 같고 점수는 0~points 정수, feedback 1~500자. 어기면 R14. */
    static List<CriterionScore> parseGrade(String raw, List<RubricItem> rubric) {
        List<JsonNode> items = JsonOutput.requireArray(JsonOutput.parseObject(raw), "criteria");
        if (items.size() != rubric.size()) {
            throw new ModelOutputException("criteria size mismatch");
        }
        List<CriterionScore> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Integer score = JsonOutput.integer(items.get(i), "score");
            String feedback = JsonOutput.string(items.get(i), "feedback");
            RubricItem r = rubric.get(i);
            if (score == null || score < 0 || score > r.points()) {
                throw new ModelOutputException("score out of range");
            }
            if (feedback == null || feedback.isBlank() || TextNormalizer.length(feedback.strip()) > 500) {
                throw new ModelOutputException("invalid feedback");
            }
            out.add(new CriterionScore(r.criterion(), r.points(), score, feedback.strip()));
        }
        return out;
    }

    private static String textAnswer(JsonNode answer, int max, String message) {
        JsonNode t = answer.get("text");
        if (t == null || !t.isString() || TextNormalizer.length(t.stringValue()) > max) {
            throw invalid(message);
        }
        return t.stringValue();
    }

    private static CorrectAnswer correctAnswer(QuestionType type, JsonNode stored) {
        return switch (type) {
            case MULTIPLE_CHOICE -> new CorrectAnswer(stored.get("correctIndex").intValue(), null, null, null);
            case SHORT_ANSWER -> {
                List<String> acc = new ArrayList<>();
                JsonNode a = stored.get("acceptedAnswers");
                if (a != null && a.isArray()) {
                    a.forEach(n -> acc.add(n.stringValue()));
                }
                yield new CorrectAnswer(null, stored.get("text").stringValue(), acc, null);
            }
            case ESSAY -> new CorrectAnswer(null, null, null, stored.get("modelAnswer").stringValue());
        };
    }

    public PageResponse<AttemptRecord> attempts(long questionId, int page, int size) {
        PageResponse.validate(page, size);
        quizzes.findQuestion(questionId)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.QUESTION_NOT_FOUND, "문제", questionId));
        List<AttemptRecord> items = quizzes.attempts(questionId, page, size).stream()
                .map(a -> new AttemptRecord(a.id(), a.questionId(), json.readValue(a.answerJson(), Object.class),
                        a.correct(), a.score(), a.maxScore(), a.gradedBy(),
                        a.criteriaJson() == null ? null : json.readValue(a.criteriaJson(),
                                new TypeReference<List<CriterionScore>>() {
                                }),
                        a.isReview(), time.toZone(a.createdAt())))
                .toList();
        return new PageResponse<>(items, page, size, quizzes.countAttempts(questionId));
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_ANSWER, message, Map.of());
    }

}
