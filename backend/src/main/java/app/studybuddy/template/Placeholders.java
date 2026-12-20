package app.studybuddy.template;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;

/** 양식 자리표시자 {{이름}} (R21). */
public final class Placeholders {

    /**
     * {{ 와 }} 사이(중괄호 없음)를 통째로 잡고 앞뒤 공백은 {@link #name(Matcher)} 에서 뗀다.
     * 예전 식 \{\{\s*([^{}]*?)\s*\}\} 는 "{{" 뒤 공백이 길면 세제곱 시간이 걸렸다(ReDoS). 이 식은 선형이다.
     */
    static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([^{}]*)\\}\\}");

    private Placeholders() {
    }

    public static List<String> names(String content) {
        List<String> out = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(content);
        while (m.find()) {
            out.add(name(m));
        }
        return out;
    }

    /** 자리표시자 이름: 안쪽 글자에서 앞뒤 공백(\s: 공백·탭·줄바꿈 등)을 뗀 것. */
    static String name(Matcher m) {
        String s = m.group(1);
        int start = 0;
        int end = s.length();
        while (start < end && isRegexSpace(s.charAt(start))) {
            start++;
        }
        while (end > start && isRegexSpace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    /** java.util.regex 의 \s (UNICODE_CHARACTER_CLASS 없이) */
    private static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    /** kind 에 없는 자리표시자, 내용 자리표시자 없음 → TEMPLATE_INVALID */
    public static void validate(TemplateKind kind, String content) {
        List<String> names = names(content);
        Set<String> unknown = new LinkedHashSet<>();
        boolean hasContent = false;
        for (String n : names) {
            if (kind.contentPlaceholders().contains(n)) {
                hasContent = true;
            } else if (!TemplateKind.COMMON.contains(n)) {
                unknown.add(n);
            }
        }
        if (!unknown.isEmpty()) {
            throw new ApiException(ErrorCode.TEMPLATE_INVALID, "이 양식 종류에서 쓸 수 없는 자리표시자가 있습니다: " + unknown,
                    Map.of("unknownPlaceholders", List.copyOf(unknown),
                            "allowedPlaceholders", allowed(kind)));
        }
        if (!hasContent) {
            throw new ApiException(ErrorCode.TEMPLATE_INVALID, "내용 자리표시자가 하나 이상 있어야 합니다.",
                    Map.of("unknownPlaceholders", List.of(), "requiredAnyOf", kind.contentPlaceholders()));
        }
    }

    private static List<String> allowed(TemplateKind kind) {
        List<String> all = new ArrayList<>(TemplateKind.COMMON);
        all.addAll(kind.contentPlaceholders());
        return all;
    }
}
