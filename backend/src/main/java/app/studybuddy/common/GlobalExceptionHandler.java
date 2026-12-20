package app.studybuddy.common;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 모든 오류를 Problem Details 로 바꾼다. 스택 트레이스·SQL 은 응답에 넣지 않는다 (R44). */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final MediaType PROBLEM = MediaType.APPLICATION_PROBLEM_JSON;

    private final long maxUploadBytes;

    public GlobalExceptionHandler(app.studybuddy.config.StudyBuddyProperties props) {
        this.maxUploadBytes = props.upload().maxBytes();
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e, HttpServletRequest req) {
        if (e.code().status().is5xxServerError()) {
            log.warn("{} {}: {}", req.getMethod(), req.getRequestURI(), e.code());
        }
        return respond(e.code(), e.getMessage(), req, e.details());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "요청 본문을 읽을 수 없습니다. JSON 형식과 값의 종류를 확인하세요.", req,
                Map.of("fieldErrors", List.of(Map.of("field", "body", "reason", "형식 오류"))));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    ResponseEntity<Map<String, Object>> missing(Exception e, HttpServletRequest req) {
        String name = e instanceof MissingServletRequestParameterException m ? m.getParameterName()
                : ((MissingServletRequestPartException) e).getRequestPartName();
        return respond(ErrorCode.VALIDATION_FAILED, "필수 값이 없습니다: " + name, req,
                Map.of("fieldErrors", List.of(Map.of("field", name, "reason", "필수"))));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, Object>> mismatch(MethodArgumentTypeMismatchException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "값의 형식이 올바르지 않습니다: " + e.getName(), req,
                Map.of("fieldErrors", List.of(Map.of("field", e.getName(), "reason", "형식 오류"))));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest req) {
        return respond(ErrorCode.FILE_TOO_LARGE, "파일 크기가 최대 " + maxUploadBytes + "바이트를 넘습니다.", req,
                Map.of("maxBytes", maxUploadBytes));
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Map<String, Object>> multipart(MultipartException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "multipart/form-data 요청이어야 합니다.", req,
                Map.of("fieldErrors", List.of(Map.of("field", "file", "reason", "multipart 필요"))));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> mediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "지원하지 않는 요청 Content-Type 입니다.", req,
                Map.of("fieldErrors", List.of(Map.of("field", "Content-Type", "reason", "지원하지 않음"))));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, Object>> noResource(NoResourceFoundException e, HttpServletRequest req) {
        return respond(ErrorCode.NOT_FOUND, "요청한 경로가 없습니다.", req, Map.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpRequestMethodNotSupportedException e, HttpServletRequest req) {
        return respond(ErrorCode.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다.", req, Map.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception e, HttpServletRequest req) {
        if (e.getClass().getName().equals("org.apache.tomcat.util.http.InvalidParameterException")) {
            // 잘못 인코딩된 쿼리 문자열. 값은 사용자 데이터라 로그에 남기지 않는다.
            return respond(ErrorCode.VALIDATION_FAILED, "요청 파라미터를 UTF-8 로 읽을 수 없습니다.", req,
                    Map.of("fieldErrors", List.of(Map.of("field", "query", "reason", "UTF-8 퍼센트 인코딩 필요"))));
        }
        // 상세 내용은 로그에만 (R44). 응답에는 일반 문장만.
        // 예외 메시지에는 SQL 바인드 값(청크 본문 등)이 들어갈 수 있어 ERROR 에는 종류·위치만, 전체는 DEBUG 로.
        log.error("처리 중 예기치 못한 오류: {} {}: {}", req.getMethod(), req.getRequestURI(), LogSafe.describe(e));
        log.debug("예기치 못한 오류 상세", e);
        return respond(ErrorCode.INTERNAL_ERROR, "서버 내부 오류가 발생했습니다.", req, Map.of());
    }

    private ResponseEntity<Map<String, Object>> respond(ErrorCode code, String detail, HttpServletRequest req,
                                                        Map<String, ?> details) {
        return ResponseEntity.status(code.status())
                .contentType(PROBLEM)
                .body(ProblemBody.of(code, detail, req.getRequestURI(), details));
    }
}
