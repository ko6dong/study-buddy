package app.studybuddy.ai;

/** 모델 출력이 JSON 이 아니거나 스키마에 맞지 않음 (R14). */
public class ModelOutputException extends RuntimeException {

    public ModelOutputException(String message) {
        super(message);
    }
}
