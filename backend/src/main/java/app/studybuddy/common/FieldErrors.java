package app.studybuddy.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 요청 필드 검사 결과를 모아 VALIDATION_FAILED 로 던진다. */
public final class FieldErrors {

    private final List<Map<String, String>> errors = new ArrayList<>();

    public FieldErrors add(String field, String reason) {
        Map<String, String> e = new LinkedHashMap<>();
        e.put("field", field);
        e.put("reason", reason);
        errors.add(e);
        return this;
    }

    public FieldErrors check(boolean ok, String field, String reason) {
        if (!ok) {
            add(field, reason);
        }
        return this;
    }

    public boolean isEmpty() {
        return errors.isEmpty();
    }

    public void throwIfAny() {
        if (!errors.isEmpty()) {
            throw validation(errors);
        }
    }

    public static ApiException single(String field, String reason) {
        return validation(List.of(Map.of("field", field, "reason", reason)));
    }

    private static ApiException validation(List<Map<String, String>> errors) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "요청 값이 올바르지 않습니다.",
                Map.of("fieldErrors", List.copyOf(errors)));
    }
}
