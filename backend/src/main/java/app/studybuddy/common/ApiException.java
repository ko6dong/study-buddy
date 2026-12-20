package app.studybuddy.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 3.11 오류 코드로 응답할 예외. detail 은 사용자에게 보이는 한국어 문장이다. */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, Object> details;

    public ApiException(ErrorCode code, String detail) {
        this(code, detail, Map.of());
    }

    public ApiException(ErrorCode code, String detail, Map<String, ?> details) {
        super(detail);
        this.code = code;
        this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ErrorCode code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }

    public static ApiException notFound(ErrorCode code, String what, long id) {
        return new ApiException(code, what + "(id " + id + ")을(를) 찾을 수 없습니다.", Map.of("id", id));
    }
}
