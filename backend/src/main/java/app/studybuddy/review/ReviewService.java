package app.studybuddy.review;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import app.studybuddy.common.FieldErrors;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TimeSource;
import app.studybuddy.quiz.QuizModels;
import app.studybuddy.quiz.QuizRepository;
import app.studybuddy.quiz.QuizService;

import org.springframework.stereotype.Service;

/** 복습 목록 (R40). */
@Service
public class ReviewService {

    /** 복습 문제 (정답 비공개, R31) */
    public record ReviewQuestion(long id, String type, String stem, List<String> options,
                                 List<QuizModels.RubricItem> rubric) {
    }

    public record DueItem(long reviewItemId, int box, LocalDate dueDate, int wrongCount, ReviewQuestion question) {
    }

    public record DueResponse(LocalDate date, List<DueItem> items) {
    }

    public record ReviewItem(long reviewItemId, String status, int box, LocalDate dueDate, int wrongCount,
                             OffsetDateTime lastAttemptAt, ReviewQuestion question) {
    }

    private final ReviewRepository reviews;
    private final QuizRepository quizzes;
    private final QuizService quizService;
    private final TimeSource time;

    public ReviewService(ReviewRepository reviews, QuizRepository quizzes, QuizService quizService, TimeSource time) {
        this.reviews = reviews;
        this.quizzes = quizzes;
        this.quizService = quizService;
        this.time = time;
    }

    public DueResponse due(Integer limit) {
        int l = limit == null ? 20 : limit;
        new FieldErrors().check(l >= 1 && l <= 100, "limit", "1~100 사이여야 합니다.").throwIfAny();
        LocalDate today = time.today();
        List<ReviewRepository.Row> rows = reviews.due(today, l);
        Map<Long, ReviewQuestion> questions = questions(rows);
        return new DueResponse(today, rows.stream()
                .map(r -> new DueItem(r.id(), r.box(), r.dueDate(), r.wrongCount(), questions.get(r.questionId())))
                .toList());
    }

    public PageResponse<ReviewItem> list(String status, int page, int size) {
        PageResponse.validate(page, size);
        if (status != null && !status.equals("ACTIVE") && !status.equals("MASTERED")) {
            throw FieldErrors.single("status", "ACTIVE 또는 MASTERED 여야 합니다.");
        }
        List<ReviewRepository.Row> rows = reviews.list(status, page, size);
        Map<Long, ReviewQuestion> questions = questions(rows);
        List<ReviewItem> items = rows.stream()
                .map(r -> new ReviewItem(r.id(), r.status().name(), r.box(), r.dueDate(), r.wrongCount(),
                        time.toZone(r.lastAttemptAt()), questions.get(r.questionId())))
                .toList();
        return new PageResponse<>(items, page, size, reviews.count(status));
    }

    private Map<Long, ReviewQuestion> questions(List<ReviewRepository.Row> rows) {
        return quizzes.findQuestions(rows.stream().map(ReviewRepository.Row::questionId).toList()).stream()
                .map(quizService::view)
                .map(v -> new ReviewQuestion(v.id(), v.type(), v.stem(), v.options(), v.rubric()))
                .collect(Collectors.toMap(ReviewQuestion::id, Function.identity()));
    }
}
