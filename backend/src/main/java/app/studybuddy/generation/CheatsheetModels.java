package app.studybuddy.generation;

import java.time.OffsetDateTime;
import java.util.List;

/** 족보 응답 구조 (명세 3.7). */
public final class CheatsheetModels {

    private CheatsheetModels() {
    }

    public record Definition(String term, String definition, List<Citation> citations) {
    }

    public record Formula(String name, String formula, String description, List<Citation> citations) {
    }

    public record ComparisonRow(String aspect, List<String> values) {
    }

    public record Comparison(String title, List<String> concepts, List<ComparisonRow> rows, List<Citation> citations) {
    }

    public record Pitfall(String text, List<Citation> citations) {
    }

    public record ExpectedQuestion(String question, String answerHint, List<Citation> citations) {
    }

    public record Category<T>(boolean notFoundInSource, List<T> items) {

        public static <T> Category<T> of(List<T> items) {
            return new Category<>(items.isEmpty(), List.copyOf(items));
        }
    }

    public record Content(Category<Definition> definitions, Category<Formula> formulas,
                          Category<Comparison> comparisons, Category<Pitfall> pitfalls,
                          Category<ExpectedQuestion> expectedQuestions) {
    }

    public record CreateRequest(List<Long> documentIds, Long templateId) {
    }

    public record Response(long id, String kind, List<Long> documentIds, Long templateId, String modelMode,
                           int droppedCount, Category<Definition> definitions, Category<Formula> formulas,
                           Category<Comparison> comparisons, Category<Pitfall> pitfalls,
                           Category<ExpectedQuestion> expectedQuestions, String markdown, OffsetDateTime createdAt) {
    }
}
