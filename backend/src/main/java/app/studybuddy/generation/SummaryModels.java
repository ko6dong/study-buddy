package app.studybuddy.generation;

import java.time.OffsetDateTime;
import java.util.List;

/** 요약본 응답 구조 (명세 3.6). */
public final class SummaryModels {

    private SummaryModels() {
    }

    public enum Mode {
        ONE_PAGE, DETAILED
    }

    public record Statement(String text, List<Citation> citations) {
    }

    public record SourceRange(long documentId, Integer pageFrom, Integer pageTo, String headingPath) {
    }

    public record Section(String title, SourceRange sourceRange, boolean notFoundInSource, List<Statement> statements) {
    }

    public record Content(List<Section> sections) {
    }

    public record CreateRequest(List<Long> documentIds, Mode mode, Long templateId) {
    }

    public record Response(long id, String kind, String mode, List<Long> documentIds, Long templateId,
                           String modelMode, int droppedCount, List<Section> sections, String markdown,
                           OffsetDateTime createdAt) {
    }
}
