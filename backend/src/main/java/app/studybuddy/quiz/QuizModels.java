package app.studybuddy.quiz;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import app.studybuddy.generation.Citation;

/** 연습문제 요청·응답 (명세 3.8). 조회 응답에는 정답·해설·근거를 넣지 않는다 (R31). */
public final class QuizModels {

    private QuizModels() {
    }

    public record CreateRequest(List<Long> documentIds, List<QuestionType> types, Difficulty difficulty, Integer count,
                                String topic) {
    }

    public record RubricItem(String criterion, int points) {
    }

    /** 정답 비공개 문제 */
    public record QuestionView(long id, int seq, String type, String difficulty, String stem, List<String> options,
                               List<RubricItem> rubric) {
    }

    public record QuizResponse(long id, List<Long> documentIds, String difficulty, String topic, int requestedCount,
                               int createdCount, int discardedCount, Map<String, Integer> discardReasons,
                               String modelMode, List<QuestionView> questions, OffsetDateTime createdAt) {
    }

    public record CorrectAnswer(Integer selectedIndex, String text, List<String> acceptedAnswers, String modelAnswer) {
    }

    public record CriterionScore(String criterion, int points, int score, String feedback) {
    }

    public record ReviewView(long reviewItemId, String status, int box, java.time.LocalDate dueDate, int wrongCount) {
    }

    public record AttemptResponse(long attemptId, long questionId, String type, boolean correct, int score,
                                  int maxScore, String gradedBy, CorrectAnswer correctAnswer, String explanation,
                                  List<Citation> citations, List<CriterionScore> criteria, ReviewView review,
                                  OffsetDateTime createdAt) {
    }

    /** 풀이 기록 항목 */
    public record AttemptRecord(long attemptId, long questionId, Object answer, boolean correct, int score,
                                int maxScore, String gradedBy, List<CriterionScore> criteria, boolean isReview,
                                OffsetDateTime createdAt) {
    }
}
