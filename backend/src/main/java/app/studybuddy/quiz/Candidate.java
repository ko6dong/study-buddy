package app.studybuddy.quiz;

import java.util.List;

import app.studybuddy.ai.JsonOutput.CitationInput;
import app.studybuddy.generation.Citation;

/** 구조 검증을 통과한 후보 문제. citations 는 근거 검증 후 채운다. */
public record Candidate(QuestionType type, String stem, List<String> options, Integer correctIndex, String answer,
                        List<String> acceptedAnswers, String modelAnswer, List<QuizModels.RubricItem> rubric,
                        String explanation, List<CitationInput> rawCitations, List<Citation> citations) {

    public Candidate withCitations(List<Citation> valid) {
        return new Candidate(type, stem, options, correctIndex, answer, acceptedAnswers, modelAnswer, rubric,
                explanation, rawCitations, valid);
    }

    public Candidate withOptions(List<String> newOptions, int newCorrectIndex) {
        return new Candidate(type, stem, newOptions, newCorrectIndex, answer, acceptedAnswers, modelAnswer, rubric,
                explanation, rawCitations, citations);
    }

    /** 검증기에 넘길 정답 텍스트 (객관식은 정답 보기, 단답은 정답, 서술형은 모범답안) */
    public String answerText() {
        return switch (type) {
            case MULTIPLE_CHOICE -> options.get(correctIndex);
            case SHORT_ANSWER -> answer;
            case ESSAY -> modelAnswer;
        };
    }
}
