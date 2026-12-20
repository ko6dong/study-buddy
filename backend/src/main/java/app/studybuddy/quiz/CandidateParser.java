package app.studybuddy.quiz;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import app.studybuddy.ai.JsonOutput;
import app.studybuddy.common.TextNormalizer;
import tools.jackson.databind.JsonNode;

/** 후보 문제 구조 검증 (R26). 실패하면 empty (사유 STRUCTURE). */
public final class CandidateParser {

    private CandidateParser() {
    }

    /** 최상위 형식 검사 (R14 대상): {"questions": [...]} */
    public static List<JsonNode> questions(String raw) {
        return JsonOutput.requireArray(JsonOutput.parseObject(raw), "questions");
    }

    public static Optional<Candidate> parse(JsonNode q, Set<QuestionType> allowedTypes) {
        if (q == null || !q.isObject()) {
            return Optional.empty();
        }
        QuestionType type;
        try {
            String t = JsonOutput.string(q, "type");
            type = t == null ? null : QuestionType.valueOf(t);
        } catch (IllegalArgumentException e) {
            type = null;
        }
        if (type == null || !allowedTypes.contains(type)) {
            return Optional.empty();
        }
        String stem = trimmed(JsonOutput.string(q, "stem"));
        String explanation = trimmed(JsonOutput.string(q, "explanation"));
        var citations = JsonOutput.citations(q);
        if (!len(stem, 1, 500) || !len(explanation, 1, 1000) || citations.isEmpty()) {
            return Optional.empty();
        }
        return switch (type) {
            case MULTIPLE_CHOICE -> multipleChoice(q, stem, explanation, citations);
            case SHORT_ANSWER -> shortAnswer(q, stem, explanation, citations);
            case ESSAY -> essay(q, stem, explanation, citations);
        };
    }

    private static Optional<Candidate> multipleChoice(JsonNode q, String stem, String explanation,
                                                      List<JsonOutput.CitationInput> citations) {
        List<String> options = JsonOutput.strings(q, "options");
        Integer correct = JsonOutput.integer(q, "correctIndex");
        if (options == null || options.size() != 4 || correct == null || correct < 0 || correct > 3) {
            return Optional.empty();
        }
        List<String> trimmed = new ArrayList<>();
        Set<String> normalized = new HashSet<>();
        for (String o : options) {
            String t = o.strip();
            if (!len(t, 1, 200) || !normalized.add(TextNormalizer.answer(t))) {
                return Optional.empty();
            }
            trimmed.add(t);
        }
        return Optional.of(new Candidate(QuestionType.MULTIPLE_CHOICE, stem, trimmed, correct, null, null, null, null,
                explanation, citations, List.of()));
    }

    private static Optional<Candidate> shortAnswer(JsonNode q, String stem, String explanation,
                                                   List<JsonOutput.CitationInput> citations) {
        String answer = trimmed(JsonOutput.string(q, "answer"));
        if (!len(answer, 1, 30)) {
            return Optional.empty();
        }
        List<String> accepted = new ArrayList<>();
        JsonNode acc = q.get("acceptedAnswers");
        if (acc != null && !acc.isNull()) {
            List<String> raw = JsonOutput.strings(q, "acceptedAnswers");
            if (raw == null || raw.size() > 5) {
                return Optional.empty();
            }
            for (String a : raw) {
                String t = a.strip();
                if (!len(t, 1, 30)) {
                    return Optional.empty();
                }
                accepted.add(t);
            }
        }
        return Optional.of(new Candidate(QuestionType.SHORT_ANSWER, stem, null, null, answer, accepted, null, null,
                explanation, citations, List.of()));
    }

    private static Optional<Candidate> essay(JsonNode q, String stem, String explanation,
                                             List<JsonOutput.CitationInput> citations) {
        String modelAnswer = trimmed(JsonOutput.string(q, "modelAnswer"));
        JsonNode rubricNode = q.get("rubric");
        if (!len(modelAnswer, 1, 2000) || rubricNode == null || !rubricNode.isArray()
                || rubricNode.size() < 2 || rubricNode.size() > 5) {
            return Optional.empty();
        }
        List<QuizModels.RubricItem> rubric = new ArrayList<>();
        int sum = 0;
        for (JsonNode r : rubricNode) {
            String criterion = trimmed(JsonOutput.string(r, "criterion"));
            Integer points = JsonOutput.integer(r, "points");
            if (!len(criterion, 1, 200) || points == null || points < 1) {
                return Optional.empty();
            }
            sum += points;
            rubric.add(new QuizModels.RubricItem(criterion, points));
        }
        if (sum != 10) {
            return Optional.empty();
        }
        return Optional.of(new Candidate(QuestionType.ESSAY, stem, null, null, null, null, modelAnswer, rubric,
                explanation, citations, List.of()));
    }

    private static String trimmed(String s) {
        return s == null ? null : s.strip();
    }

    private static boolean len(String s, int min, int max) {
        if (s == null) {
            return false;
        }
        int n = TextNormalizer.length(s);
        return n >= min && n <= max;
    }
}
