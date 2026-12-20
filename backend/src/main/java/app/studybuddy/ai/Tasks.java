package app.studybuddy.ai;

import java.util.List;

import app.studybuddy.document.ChunkRow;

/** 모델 호출의 구조화 입력. PromptBuilder 가 프롬프트로, FakeChatGateway 가 결정적 출력으로 바꾼다. */
public final class Tasks {

    private Tasks() {
    }

    /** 요약 섹션 하나(또는 그 40개 묶음 하나). */
    public record SummaryTask(String sectionTitle, String mode, List<ChunkRow> chunks, int maxStatements,
                              int alreadyProduced) {
    }

    /** 족보 묶음(최대 40청크) 하나. */
    public record CheatsheetTask(List<ChunkRow> chunks, int batchIndex) {
    }

    /** 연습문제 한 라운드. types 는 만들 문제 유형을 순서대로 나열한 것(개수 = 요청 수). */
    public record QuizTask(List<ChunkRow> chunks, List<String> types, String difficulty, String topic, int cursor) {
    }

    /** 정답-근거 일치 검증 (R28). */
    public record VerifyTask(String type, String stem, List<String> options, Integer correctIndex, String answerText,
                             List<ChunkRow> chunks) {
    }

    public record RubricItem(String criterion, int points) {
    }

    /** 서술형 채점 (R34). */
    public record GradeTask(String stem, List<RubricItem> rubric, String modelAnswer, String answer,
                            List<ChunkRow> chunks) {
    }
}
