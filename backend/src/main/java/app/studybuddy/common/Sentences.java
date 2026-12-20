package app.studybuddy.common;

import java.util.ArrayList;
import java.util.List;

/**
 * 문장 경계 (R6): '.', '?', '!' 뒤 공백, '다.' 뒤 공백, 줄바꿈.
 * 잘라낸 조각은 원문 그대로(앞뒤 공백 포함)여서 이어 붙이면 원문이 된다.
 */
public final class Sentences {

    private Sentences() {
    }

    /** 원문을 문장 경계로 나눈다. 각 조각은 경계 문자(공백·줄바꿈 포함)까지 포함한다. */
    public static List<String> splitKeepingDelimiters(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            boolean boundaryEnd = false;
            int end = i + 1;
            if (c == '\n') {
                boundaryEnd = true;
            } else if ((c == '.' || c == '?' || c == '!') && i + 1 < n && Character.isWhitespace(text.charAt(i + 1))) {
                boundaryEnd = true;
                // 뒤따르는 공백 하나까지 앞 문장에 붙인다.
                end = i + 2;
            }
            if (boundaryEnd) {
                out.add(text.substring(start, end));
                start = end;
                i = end - 1;
            }
        }
        if (start < n) {
            out.add(text.substring(start));
        }
        return out;
    }

    /** 첫 문장 (R17): 앞뒤 공백을 뗀 첫 번째 비어 있지 않은 문장, 최대 200자. 없으면 빈 문자열. */
    public static String first(String text) {
        for (String s : splitKeepingDelimiters(text)) {
            String t = s.strip();
            if (!t.isEmpty()) {
                return truncate(t, 200);
            }
        }
        return "";
    }

    public static String truncate(String s, int maxCodePoints) {
        if (s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        int end = s.offsetByCodePoints(0, maxCodePoints);
        return s.substring(0, end).strip();
    }
}
