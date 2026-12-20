package app.studybuddy.document;

/** 텍스트 추출 실패 → FAILED TEXT_EXTRACTION_FAILED (R5). */
public class ExtractionException extends Exception {

    public ExtractionException(String message, Throwable cause) {
        super(message, cause);
    }
}
