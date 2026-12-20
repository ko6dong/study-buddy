package app.studybuddy.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.studybuddy.generation.Citation;

/** 각주 번호 매기기. 같은 근거(청크+quote)는 같은 번호를 쓴다. */
public final class Footnotes {

    private final Map<String, Integer> numbers = new LinkedHashMap<>();
    private final List<String> lines = new ArrayList<>();

    public String refs(List<Citation> citations) {
        StringBuilder sb = new StringBuilder();
        for (Citation c : citations) {
            String key = c.chunkId() + "\u0000" + c.quote();
            Integer n = numbers.get(key);
            if (n == null) {
                n = numbers.size() + 1;
                numbers.put(key, n);
                lines.add("[^" + n + "]: " + describe(c));
            }
            sb.append("[^").append(n).append(']');
        }
        return sb.toString();
    }

    static String describe(Citation c) {
        StringBuilder sb = new StringBuilder(MarkdownText.inline(c.documentTitle()));
        if (c.page() != null) {
            sb.append(", p.").append(c.page());
        } else if (c.headingPath() != null) {
            sb.append(", ").append(MarkdownText.inline(c.headingPath()));
        }
        sb.append(", \"").append(MarkdownText.inline(c.quote())).append('"');
        return sb.toString();
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    public String render() {
        return String.join("\n", lines);
    }
}
