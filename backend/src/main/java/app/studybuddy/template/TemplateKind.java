package app.studybuddy.template;

import java.util.List;

public enum TemplateKind {
    SUMMARY(List.of("sections")),
    CHEATSHEET(List.of("definitions", "formulas", "comparisons", "pitfalls", "expectedQuestions"));

    public static final List<String> COMMON = List.of("title", "generatedAt", "sources");

    private final List<String> contentPlaceholders;

    TemplateKind(List<String> contentPlaceholders) {
        this.contentPlaceholders = contentPlaceholders;
    }

    public List<String> contentPlaceholders() {
        return contentPlaceholders;
    }
}
