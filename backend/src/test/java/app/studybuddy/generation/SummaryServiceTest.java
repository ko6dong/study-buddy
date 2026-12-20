package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.List;

import app.studybuddy.ai.ModelOutputException;
import app.studybuddy.document.ChunkRow;
import app.studybuddy.generation.SummaryModels.Mode;
import app.studybuddy.generation.SummaryModels.Section;
import app.studybuddy.generation.SummaryModels.SourceRange;
import app.studybuddy.generation.SummaryModels.Statement;
import app.studybuddy.template.Footnotes;
import org.junit.jupiter.api.Test;

import static app.studybuddy.support.Chunks.chunk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SummaryServiceTest {

    private static final Citation CITE = new Citation(1, 12, "운영체제", 2, null, "프로세스는 실행 중인 프로그램");

    private static Section section(String title, int statements) {
        List<Statement> st = new ArrayList<>();
        for (int i = 0; i < statements; i++) {
            st.add(new Statement(title + " 문장 " + i, List.of(CITE)));
        }
        return new Section(title, new SourceRange(12, null, null, null), statements == 0, st);
    }

    @Test
    void ac23_onePageKeepsThreePerSection() {
        List<Section> out = SummaryService.applyLimits(List.of(section("A", 5)), Mode.ONE_PAGE);
        assertThat(out.get(0).statements()).hasSize(3);
    }

    @Test
    void ac23_onePageTotalThirtyDropsTrailingSections() {
        List<Section> in = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            in.add(section("섹션" + i, 3));
        }
        List<Section> out = SummaryService.applyLimits(in, Mode.ONE_PAGE);
        assertThat(out).hasSize(10);
        assertThat(out.stream().mapToInt(s -> s.statements().size()).sum()).isEqualTo(30);
        assertThat(out.get(9).title()).isEqualTo("섹션10");
    }

    @Test
    void r19_detailedKeepsFifteenPerSection_notFoundSectionsStay() {
        List<Section> out = SummaryService.applyLimits(List.of(section("A", 20), section("B", 0)), Mode.DETAILED);
        assertThat(out.get(0).statements()).hasSize(15);
        assertThat(out.get(1).notFoundInSource()).isTrue();
    }

    @Test
    void ac24_statementWithOnlyInvalidCitationIsDropped() {
        List<ChunkRow> batch = List.of(chunk(1, "프로세스는 실행 중인 프로그램이다."));
        SummaryService.Batch b = SummaryService.parse("""
                {"statements":[
                  {"text":"좋은 문장","citations":[{"chunkId":1,"quote":"프로세스는 실행 중인"}]},
                  {"text":"나쁜 문장","citations":[{"chunkId":9999,"quote":"프로세스는 실행 중인"}]}]}
                """, batch);
        assertThat(b.statements()).extracting(Statement::text).containsExactly("좋은 문장");
        assertThat(b.dropped()).isEqualTo(1);
    }

    @Test
    void r19_lengthViolationsAreDiscardedButNotCountedAsDropped() {
        List<ChunkRow> batch = List.of(chunk(1, "프로세스는 실행 중인 프로그램이다."));
        String cite = "[{\"chunkId\":1,\"quote\":\"프로세스는 실행 중인\"}]";
        SummaryService.Batch b = SummaryService.parse("{\"statements\":["
                + "{\"text\":\"" + "가".repeat(300) + "\",\"citations\":" + cite + "},"
                + "{\"text\":\"" + "가".repeat(301) + "\",\"citations\":" + cite + "},"
                + "{\"text\":\"   \",\"citations\":" + cite + "},"
                + "{\"text\":\"" + "나".repeat(301) + "\",\"citations\":[{\"chunkId\":9999,\"quote\":\"없는 청크\"}]}]}",
                batch);
        assertThat(b.statements()).hasSize(1);
        assertThat(b.dropped()).isZero(); // droppedCount 는 근거 실패만 센다 (R19)
    }

    @Test
    void ac26_modelPageIsIgnored() {
        List<ChunkRow> batch = List.of(chunk(1, "프로세스는 실행 중인 프로그램이다.", 17, null));
        SummaryService.Batch b = SummaryService.parse("""
                {"statements":[{"text":"t","citations":[{"chunkId":1,"quote":"프로세스는 실행 중인","page":99}]}]}
                """, batch);
        assertThat(b.statements().get(0).citations().get(0).page()).isEqualTo(17);
    }

    @Test
    void ac28_sectionWithoutValidCitationsRendersNotInSource() {
        Section empty = new Section("2장", new SourceRange(12, null, null, null), true, List.of());
        String md = SummaryService.renderSections(List.of(section("1장", 1), empty), new Footnotes());
        assertThat(md).contains("## 2장\n자료에 없음");
        assertThat(md).contains("- 1장 문장 0[^1]");
    }

    @Test
    void r14_missingStatementsArrayIsSchemaError() {
        assertThatThrownBy(() -> SummaryService.parse("{\"foo\":1}", List.of())).isInstanceOf(ModelOutputException.class);
        assertThatThrownBy(() -> SummaryService.parse("not json", List.of())).isInstanceOf(ModelOutputException.class);
    }
}
