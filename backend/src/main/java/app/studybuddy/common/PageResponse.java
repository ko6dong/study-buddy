package app.studybuddy.common;

import java.util.List;

/** 목록 응답 (명세 3.1). */
public record PageResponse<T>(List<T> items, int page, int size, long totalElements) {

    public static void validate(int page, int size) {
        new FieldErrors()
                .check(page >= 0, "page", "0 이상이어야 합니다.")
                .check(size >= 1 && size <= 100, "size", "1~100 사이여야 합니다.")
                .throwIfAny();
    }
}
