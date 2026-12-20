package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.studybuddy.document.ChunkRow;
import app.studybuddy.generation.CheatsheetModels.Content;
import app.studybuddy.generation.CheatsheetModels.Definition;
import org.junit.jupiter.api.Test;

import static app.studybuddy.support.Chunks.chunk;
import static org.assertj.core.api.Assertions.assertThat;

class CheatsheetServiceTest {

    private static final Citation CITE = new Citation(1, 12, "운영체제", null, null, "교착상태는 상호");
    private final List<ChunkRow> batch = List.of(chunk(1, "교착상태는 상호 배제와 순환 대기가 있을 때 생긴다."));

    private static CheatsheetService.Batch defs(String... terms) {
        List<Definition> d = new ArrayList<>();
        for (String t : terms) {
            d.add(new Definition(t, "정의 " + t, List.of(CITE)));
        }
        return new CheatsheetService.Batch(d, List.of(), List.of(), List.of(), List.of(), 0);
    }

    @Test
    void ac35_dedupeByNormalizedTermKeepsFirst() {
        Content c = CheatsheetService.merge(List.of(defs("교착상태"), defs("교착 상태 ", "교착상태")));
        assertThat(c.definitions().items()).extracting(Definition::term).containsExactly("교착상태", "교착 상태 ");
    }

    @Test
    void ac35_definitionsCappedAtThirty() {
        String[] terms = new String[35];
        for (int i = 0; i < 35; i++) {
            terms[i] = "용어" + i;
        }
        assertThat(CheatsheetService.merge(List.of(defs(terms))).definitions().items()).hasSize(30);
    }

    @Test
    void ac36_comparisonWithMismatchedValuesIsDropped() {
        CheatsheetService.Batch b = CheatsheetService.parse("""
                {"definitions":[],"formulas":[],"pitfalls":[],"expectedQuestions":[],
                 "comparisons":[
                   {"title":"프로세스 vs 스레드","concepts":["프로세스","스레드"],
                    "rows":[{"aspect":"주소 공간","values":["독립","공유","?"]}],
                    "citations":[{"chunkId":1,"quote":"교착상태는 상호"}]},
                   {"title":"좋은 표","concepts":["A","B"],"rows":[{"aspect":"x","values":["1","2"]}],
                    "citations":[{"chunkId":1,"quote":"교착상태는 상호"}]}]}
                """, batch);
        assertThat(b.comparisons()).hasSize(1);
        assertThat(b.dropped()).isEqualTo(1);
    }

    @Test
    void r20_fieldLengthViolationsAreNotCountedAsDropped() {
        CheatsheetService.Batch b = CheatsheetService.parse("{\"formulas\":[],\"comparisons\":[],\"expectedQuestions\":[],"
                + "\"definitions\":["
                + "{\"term\":\"" + "가".repeat(201) + "\",\"definition\":\"d\",\"citations\":[{\"chunkId\":1,\"quote\":\"교착상태는 상호\"}]},"
                + "{\"term\":\"교착상태\",\"definition\":\"d\",\"citations\":[{\"chunkId\":9,\"quote\":\"교착상태는 상호\"}]}],"
                + "\"pitfalls\":[{\"text\":\"\",\"citations\":[{\"chunkId\":1,\"quote\":\"교착상태는 상호\"}]}]}", batch);
        assertThat(b.definitions()).isEmpty();
        assertThat(b.pitfalls()).isEmpty();
        assertThat(b.dropped()).isEqualTo(1); // 근거 실패 1개만
    }

    @Test
    void r13_emptyCategoriesAreNotFound_r20_sortedConceptsDedupe() {
        CheatsheetModels.Comparison a = new CheatsheetModels.Comparison("t1", List.of("A", "B"),
                List.of(new CheatsheetModels.ComparisonRow("x", List.of("1", "2"))), List.of(CITE));
        CheatsheetModels.Comparison b = new CheatsheetModels.Comparison("t2", List.of("B", "A"),
                List.of(new CheatsheetModels.ComparisonRow("x", List.of("1", "2"))), List.of(CITE));
        Content c = CheatsheetService.merge(List.of(new CheatsheetService.Batch(List.of(), List.of(), List.of(a, b),
                List.of(), List.of(), 0)));
        assertThat(c.comparisons().items()).hasSize(1);
        assertThat(c.formulas().notFoundInSource()).isTrue();
        Map<String, java.util.function.Function<app.studybuddy.template.Footnotes, String>> r = CheatsheetService.renderers(c);
        assertThat(r.get("formulas").apply(new app.studybuddy.template.Footnotes())).isEqualTo("자료에 없음");
        assertThat(r.get("comparisons").apply(new app.studybuddy.template.Footnotes())).contains("| 항목 | A | B |");
    }
}
