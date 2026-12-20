package app.studybuddy.template;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.generation.Citation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateTest {

    @Test
    void ac37_unknownPlaceholderRejected() {
        assertThatThrownBy(() -> Placeholders.validate(TemplateKind.CHEATSHEET, "# {{title}}\n{{definitions}}\n{{foo}}"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.TEMPLATE_INVALID);
                    assertThat(e.details().get("unknownPlaceholders")).isEqualTo(List.of("foo"));
                });
        // 다른 kind 의 자리표시자도 거부
        assertThatThrownBy(() -> Placeholders.validate(TemplateKind.SUMMARY, "{{sections}} {{definitions}}"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void ac38_noContentPlaceholderRejected() {
        assertThatThrownBy(() -> Placeholders.validate(TemplateKind.CHEATSHEET, "# {{title}}\n{{generatedAt}}"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.TEMPLATE_INVALID));
        Placeholders.validate(TemplateKind.SUMMARY, "{{ sections }}");
    }

    @Test
    void ac39_missingSourcesAppendsFootnotesAndOmitsOtherCategories() {
        Citation c = new Citation(1, 12, "운영체제 3장", 17, null, "교착상태는 순환 대기");
        Map<String, Function<Footnotes, String>> content = new LinkedHashMap<>();
        content.put("definitions", fn -> "- **교착상태**: 정의" + fn.refs(List.of(c)));
        content.put("formulas", fn -> "- 공식" + fn.refs(List.of(new Citation(2, 12, "운영체제 3장", 18, null, "다른 근거 문장"))));
        String md = TemplateRenderer.render("# 시험 직전\n{{definitions}}", "운영체제 3장", OffsetDateTime.now(), content);
        assertThat(md).startsWith("# 시험 직전");
        assertThat(md).doesNotContain("공식").doesNotContain("[^2]");
        assertThat(md).endsWith("[^1]: 운영체제 3장, p.17, \"교착상태는 순환 대기\"\n");
    }

    @Test
    void r21_sourcesPlaceholderAndHeadingPathFootnote() {
        Citation c = new Citation(1, 12, "노트", null, "1장 > 1.2", "라운드 로빈은 선점형");
        String md = TemplateRenderer.render("{{sources}}\n# {{title}}\n{{sections}}", "노트", OffsetDateTime.now(),
                Map.of("sections", fn -> "- 문장" + fn.refs(List.of(c, c))));
        assertThat(md).startsWith("[^1]: 노트, 1장 > 1.2, \"라운드 로빈은 선점형\"");
        assertThat(md).contains("- 문장[^1][^1]");
    }
}
