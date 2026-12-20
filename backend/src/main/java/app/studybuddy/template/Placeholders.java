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

    static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*\\}\\}");

    private Placeholders() {
    }

    public static List<String> names(String content) {
        List<String> out = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(content);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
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
