package app.studybuddy.document;

import java.util.List;

public record ExtractedDocument(List<SourceUnit> units, Integer pageCount) {

    public boolean hasText() {
        return units.stream().anyMatch(u -> !u.text().isBlank());
    }
}
