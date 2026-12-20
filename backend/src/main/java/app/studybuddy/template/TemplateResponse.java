package app.studybuddy.template;

import java.time.OffsetDateTime;

public record TemplateResponse(long id, String kind, String name, String content, OffsetDateTime createdAt) {
}
