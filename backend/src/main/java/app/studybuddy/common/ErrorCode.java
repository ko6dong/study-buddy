package app.studybuddy.common;

import org.springframework.http.HttpStatus;

/** 오류 코드 (명세 3.11). */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    EMPTY_FILE(HttpStatus.BAD_REQUEST),
    UNSUPPORTED_FILE_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    DUPLICATE_DOCUMENT(HttpStatus.CONFLICT),
    DOCUMENT_NOT_FOUND(HttpStatus.NOT_FOUND),
    DOCUMENT_NOT_READY(HttpStatus.CONFLICT),
    CHUNK_NOT_FOUND(HttpStatus.NOT_FOUND),
    TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND),
    TEMPLATE_INVALID(HttpStatus.BAD_REQUEST),
    TEMPLATE_KIND_MISMATCH(HttpStatus.BAD_REQUEST),
    DUPLICATE_TEMPLATE_NAME(HttpStatus.CONFLICT),
    SUMMARY_NOT_FOUND(HttpStatus.NOT_FOUND),
    CHEATSHEET_NOT_FOUND(HttpStatus.NOT_FOUND),
    QUIZ_NOT_FOUND(HttpStatus.NOT_FOUND),
    QUESTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    NOT_IN_SOURCE(HttpStatus.UNPROCESSABLE_CONTENT),
    NO_VALID_QUESTIONS(HttpStatus.UNPROCESSABLE_CONTENT),
    INVALID_ANSWER(HttpStatus.BAD_REQUEST),
    MODEL_OUTPUT_INVALID(HttpStatus.BAD_GATEWAY),
    MODEL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 요약본·족보 요청이 모델 호출·청크 상한을 넘음 (비용 상한) */
    GENERATION_TOO_LARGE(HttpStatus.UNPROCESSABLE_CONTENT),
    /** 자료 처리 대기열이 가득 참 */
    INGEST_BUSY(HttpStatus.SERVICE_UNAVAILABLE),
    /** Host 헤더가 이 서버 주소가 아님 (DNS 리바인딩 방어) */
    FORBIDDEN_HOST(HttpStatus.FORBIDDEN),
    /** 쓰기 요청의 Origin 이 허용 목록에 없거나 X-Study-Buddy 헤더가 없음 (CSRF 방어) */
    FORBIDDEN_ORIGIN(HttpStatus.FORBIDDEN),
    /** 명세 표에 없는 경로·메서드 오류용 */
    NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
