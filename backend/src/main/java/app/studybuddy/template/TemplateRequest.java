package app.studybuddy.template;

public record TemplateRequest(TemplateKind kind, String name, String content) {
}
