package app.studybuddy.template;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;

/**
 * 양식 렌더링 (R21). 서버가 결정적으로 자리표시자를 바꾼다. 모델은 양식을 보지 않는다.
 * 양식에 없는 내용 자리표시자의 내용은 넣지 않는다. 각주는 본문에 나온 순서대로 번호를 매기고
 * {{sources}} 가 없으면 문서 끝에 붙인다.
 */
public final class TemplateRenderer {

    private TemplateRenderer() {
    }

    public static String render(String template, String title, OffsetDateTime generatedAt,
                                Map<String, Function<Footnotes, String>> content) {
        Footnotes footnotes = new Footnotes();
        // 1차: 내용 자리표시자를 렌더링해 각주 번호를 확정한다.
        StringBuilder out = new StringBuilder();
        Matcher m = Placeholders.PLACEHOLDER.matcher(template);
        int last = 0;
        boolean hasSources = false;
        while (m.find()) {
            out.append(template, last, m.start());
            String name = Placeholders.name(m);
            switch (name) {
                case "title" -> out.append(MarkdownText.inline(title));
                case "generatedAt" -> out.append(generatedAt.toString());
                case "sources" -> {
                    out.append("\u0000SOURCES\u0000");
                    hasSources = true;
                }
                default -> {
                    Function<Footnotes, String> f = content.get(name);
                    if (f != null) {
                        out.append(f.apply(footnotes));
                    }
                }
            }
            last = m.end();
        }
        out.append(template.substring(last));
        String body = out.toString();
        String sources = footnotes.render();
        if (hasSources) {
            body = body.replace("\u0000SOURCES\u0000", sources);
        } else if (!footnotes.isEmpty()) {
            body = body.stripTrailing() + "\n\n" + sources;
        }
        return body.stripTrailing() + "\n";
    }
}
