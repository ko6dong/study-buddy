package app.studybuddy.template;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** 보안 검토: 자리표시자 정규식 ReDoS ("{{" + 공백 3000개가 API 로 22초). */
class PlaceholdersRedosTest {

    private static final Pattern OLD = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*\\}\\}");

    private static List<String> oldNames(String s) {
        Matcher m = OLD.matcher(s);
        List<String> out = new java.util.ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    void longWhitespaceIsLinear() {
        String content = "{{" + " ".repeat(20_000) + "\n{{sections}}" + "{{ ".repeat(20_000) + "{{\t\n".repeat(10_000);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            assertThat(Placeholders.names(content)).containsExactly("sections");
            Placeholders.validate(TemplateKind.SUMMARY, content);
        });
    }

    @Test
    void namesMatchOldRegexOnRandomInput() {
        char[] alphabet = {'{', '}', ' ', '\t', '\n', 'a', '가', '\u3000'};
        Random random = new Random(7);
        for (int n = 0; n < 100_000; n++) {
            int len = random.nextInt(16);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) {
                sb.append(alphabet[random.nextInt(alphabet.length)]);
            }
            String s = sb.toString();
            assertThat(Placeholders.names(s)).as("[%s]", s).isEqualTo(oldNames(s));
        }
        assertThat(Placeholders.names("{{ sections }} {{\ttitle\n}} {{ \u3000x }}"))
                .containsExactly("sections", "title", "\u3000x");
    }
}
