package app.studybuddy.document;

import java.util.ArrayList;
import java.util.List;

import app.studybuddy.support.TestPdfs;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextExtractorTest {

    @Test
    void ac13_markdownHeadingPath() {
        String md = "# 1장 프로세스\n## 1.2 스케줄링\n" + "라운드 로빈은 시간 할당량을 돌아가며 주는 방식이다. ".repeat(3) + "\n";
        ExtractedDocument doc = TextExtractor.markdown(md);
        assertThat(doc.units()).hasSize(1);
        SourceUnit u = doc.units().get(0);
        assertThat(u.headingPath()).isEqualTo("1장 프로세스 > 1.2 스케줄링");
        assertThat(u.page()).isNull();
    }

    @Test
    void r5_markdownPrefaceHasNullPath_r18_sectionsAreLevel1And2() {
        String md = """
                머리 본문입니다.
                # 1장
                1장 본문.
                ### 1.0.1 깊은 제목
                깊은 본문.
                ## 1.1 절
                절 본문.
                ```
                # 코드 안의 제목은 제목이 아니다
                ```
                # 2장
                2장 본문.
                """;
        List<SourceUnit> units = TextExtractor.markdown(md).units();
        assertThat(units).extracting(SourceUnit::headingPath)
                .containsExactly(null, "1장", "1장 > 1.0.1 깊은 제목", "1장 > 1.1 절", "2장");
        assertThat(units).extracting(SourceUnit::sectionTitle)
                .containsExactly("머리말", "1장", "1장", "1.1 절", "2장");
        assertThat(units).extracting(SourceUnit::sectionSeq).containsExactly(0, 1, 1, 2, 3);
        assertThat(units.get(3).text()).contains("# 코드 안의 제목은 제목이 아니다");
    }

    @Test
    void r5_txtIsSingleUnit() {
        ExtractedDocument doc = TextExtractor.text("본문\n\n둘째 문단");
        assertThat(doc.units()).singleElement().satisfies(u -> {
            assertThat(u.page()).isNull();
            assertThat(u.headingPath()).isNull();
            assertThat(u.sectionTitle()).isEqualTo("본문");
        });
    }

    @Test
    void ac1_pdfPagesExtracted() throws Exception {
        List<String> pages = List.of(
                TestPdfs.koOrEn("교착상태는 프로세스가 서로 기다리는 상태다.", "Deadlock is a state where processes wait."),
                TestPdfs.koOrEn("상호 배제는 자원을 한 번에 하나만 쓰는 조건이다.", "Mutual exclusion is a condition."),
                TestPdfs.koOrEn("순환 대기는 원형으로 기다리는 조건이다.", "Circular wait is a condition."));
        ExtractedDocument doc = TextExtractor.pdf(TestPdfs.pages(pages));
        assertThat(doc.pageCount()).isEqualTo(3);
        assertThat(doc.units()).extracting(SourceUnit::page).containsExactly(1, 2, 3);
        assertThat(doc.units().get(0).text()).contains(TestPdfs.koOrEn("교착상태", "Deadlock"));
    }

    @Test
    void ac12_scannedPdfWithoutTextHasNoText() throws Exception {
        List<String> pages = new ArrayList<>();
        pages.add(null);
        pages.add(null);
        ExtractedDocument doc = TextExtractor.pdf(TestPdfs.pages(pages));
        assertThat(doc.pageCount()).isEqualTo(2);
        assertThat(doc.hasText()).isFalse();
    }

    @Test
    void r18_pdfWithoutBookmarksUsesTenPageSections() throws Exception {
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            pages.add("Page " + i + " has a sentence.");
        }
        ExtractedDocument doc = TextExtractor.pdf(TestPdfs.pages(pages));
        assertThat(doc.units()).extracting(SourceUnit::sectionTitle).containsOnly("p.1–10", "p.11–20", "p.21–25");
        assertThat(doc.units().get(24).sectionTitle()).isEqualTo("p.21–25");
    }

    @Test
    void r18_pdfBookmarksDefineSections() throws Exception {
        List<String> pages = List.of("Intro text here.", "Chapter one text.", "More chapter one.", "Chapter two text.");
        byte[] pdf = TestPdfs.build(pages, List.of(new TestPdfs.Bookmark("Chapter 1", 2), new TestPdfs.Bookmark("Chapter 2", 4)));
        ExtractedDocument doc = TextExtractor.pdf(pdf);
        assertThat(doc.units()).extracting(SourceUnit::sectionTitle)
                .containsExactly("머리말", "Chapter 1", "Chapter 1", "Chapter 2");
    }

    @Test
    void r5_brokenPdfFailsExtraction() {
        byte[] broken = "%PDF-1.7 this is not really a pdf".getBytes();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> TextExtractor.pdf(broken))
                .isInstanceOf(ExtractionException.class);
    }
}
