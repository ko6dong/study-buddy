package app.studybuddy.document;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.studybuddy.support.TestPdfs;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** 보안 검토: Markdown 제목 ReDoS, 추출 한도(압축 폭탄), 처리 중 취소. */
class TextExtractorLimitsTest {

    /** 예전 구현 (동작 비교용) */
    private static final Pattern OLD_ATX = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?[ \\t]*$");
    private static final Pattern OLD_CLOSING = Pattern.compile("(?:^|[ \\t]+)#+$");

    private static TextExtractor.Heading old(String line) {
        Matcher m = OLD_ATX.matcher(line);
        if (!m.matches()) {
            return null;
        }
        String title = m.group(2) == null ? "" : OLD_CLOSING.matcher(m.group(2)).replaceAll("").strip();
        return new TextExtractor.Heading(m.group(1).length(), title);
    }

    @Test
    void atxHeadingMatchesOldRegexOnRandomLines() {
        char[] alphabet = {' ', '\t', '#', 'a', '가', '\u3000', '\u2028', '\u0085', '\u000B'};
        Random random = new Random(42);
        for (int n = 0; n < 200_000; n++) {
            int len = random.nextInt(14);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) {
                sb.append(alphabet[random.nextInt(alphabet.length)]);
            }
            String line = sb.toString();
            assertThat(TextExtractor.atxHeading(line)).as("[%s]", line).isEqualTo(old(line));
        }
        for (String line : List.of("# 제목", "   ### 제목 ###", "#### 닫는 표시 #####   ", "# 제목#", "#", "#######",
                "    # 들여쓰기 4칸", "#제목", "## a # b ##", "# ##", "##   ", "# \t a\t#\t")) {
            assertThat(TextExtractor.atxHeading(line)).as(line).isEqualTo(old(line));
        }
    }

    @Test
    void longWhitespaceHeadingLineIsLinear() {
        // 예전 정규식은 이 줄 하나에 수 초가 걸렸다 (보안 검토 재현값: 32k 공백).
        String line = "# a" + " ".repeat(32_000) + "#x";
        String md = (line + "\n").repeat(20) + "# a" + " \t".repeat(50_000) + "#\n본문";
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            TextExtractor.Heading h = TextExtractor.atxHeading(line);
            assertThat(h).isNotNull();
            assertThat(h.title()).startsWith("a").endsWith("#x");
            ExtractedDocument doc = TextExtractor.markdown(md);
            assertThat(doc.units()).isNotEmpty();
        });
    }

    private static TextExtractor.Limits limits(int maxPages, long maxChars, Runnable checkpoint) {
        return new TextExtractor.Limits(maxPages, maxChars, 64L << 20, checkpoint);
    }

    @Test
    void veryLongHeadingsAreClippedToFitColumns() {
        String md = ("# " + "a".repeat(5000) + " #x\n").repeat(1) + ("## " + "b".repeat(5000) + "\n") + ("### " + "c ".repeat(3000) + "\n")
                + ("#### " + "d".repeat(900) + "\n") + ("##### " + "e".repeat(900) + "\n") + ("###### " + "f".repeat(900) + "\n") + "본문\n";
        SourceUnit u = TextExtractor.markdown(md).units().get(0);
        assertThat(u.sectionTitle().codePointCount(0, u.sectionTitle().length())).isLessThanOrEqualTo(TextExtractor.TITLE_MAX);
        assertThat(u.headingPath().length()).isLessThanOrEqualTo(TextExtractor.PATH_MAX);
        assertThat(u.sectionPath().length()).isLessThanOrEqualTo(TextExtractor.PATH_MAX);
        assertThat(u.sectionTitle()).startsWith("bbb").endsWith("\u2026");
    }

    @Test
    void textAndMarkdownCharCap() {
        byte[] txt = "가".repeat(1001).getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> TextExtractor.extract(MediaKind.TEXT, txt, limits(10, 1000, () -> {
        }))).isInstanceOf(TextExtractor.TooLargeException.class);
        assertThatThrownBy(() -> TextExtractor.extract(MediaKind.MARKDOWN, txt, limits(10, 1000, () -> {
        }))).isInstanceOf(TextExtractor.TooLargeException.class);
        byte[] ok = "가".repeat(1000).getBytes(StandardCharsets.UTF_8);
        assertThat(assertDoesNotThrow(MediaKind.TEXT, ok, 1000).hasText()).isTrue();
    }

    private static ExtractedDocument assertDoesNotThrow(MediaKind kind, byte[] bytes, long maxChars) {
        try {
            return TextExtractor.extract(kind, bytes, limits(10, maxChars, () -> {
            }));
        } catch (ExtractionException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void pdfPageCap() {
        byte[] pdf = TestPdfs.pages(Collections.nCopies(5, "Page text about deadlock."));
        assertThatThrownBy(() -> TextExtractor.pdf(pdf, limits(4, 1_000_000, () -> {
        }))).isInstanceOf(TextExtractor.TooLargeException.class).hasMessageContaining("5 pages");
    }

    @Test
    void pdfCharCapStopsBeforeWholeDocumentIsExtracted() throws Exception {
        String pageText = TestPdfs.sentences("Deadlock needs four conditions at the same time.", 1500);
        byte[] pdf = TestPdfs.pages(Collections.nCopies(20, pageText));
        // 한도 안이면 그대로 뽑힌다.
        ExtractedDocument all = TextExtractor.pdf(pdf, limits(100, 1_000_000, () -> {
        }));
        assertThat(all.units()).hasSize(20);
        // 한도를 넘으면 페이지를 끝까지 돌지 않고 멈춘다(글리프 단위로 센다).
        AtomicInteger checks = new AtomicInteger();
        assertThatThrownBy(() -> TextExtractor.pdf(pdf, limits(100, 3000, checks::incrementAndGet)))
                .isInstanceOf(TextExtractor.TooLargeException.class);
        assertThat(checks.get()).isLessThan(10);
    }

    @Test
    void checkpointExceptionPropagatesUnwrapped() {
        byte[] pdf = TestPdfs.pages(List.of("one", "two", "three"));
        RuntimeException stop = new IllegalStateException("cancelled");
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> TextExtractor.pdf(pdf, limits(10, 1_000_000, () -> {
            if (calls.incrementAndGet() == 2) {
                throw stop;
            }
        }))).isSameAs(stop);
    }

    @Test
    void chunkerCallsCheckpointAndStops() {
        Chunker chunker = new Chunker(500, 50, 512, s -> s.length() / 2);
        List<SourceUnit> units = new ArrayList<>();
        units.add(new SourceUnit(null, null, "문장입니다. ".repeat(5000), 0, "본문", null));
        AtomicInteger calls = new AtomicInteger();
        RuntimeException stop = new IllegalStateException("cancelled");
        assertThatThrownBy(() -> chunker.chunk(units, () -> {
            if (calls.incrementAndGet() > 3) {
                throw stop;
            }
        })).isSameAs(stop);
        assertThat(calls.get()).isEqualTo(4);
    }
}
