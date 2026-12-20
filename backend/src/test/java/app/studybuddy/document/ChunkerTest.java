package app.studybuddy.document;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkerTest {

    private final Chunker chunker = new Chunker(500, 50, 512, s -> s.length() / 2 + 4);

    private static String koreanSentences(int approxChars) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        while (sb.length() < approxChars) {
            sb.append("교착상태 예시 문장 ").append(i++).append("번은 순환 대기와 점유 대기를 설명한다. ");
        }
        return sb.toString().strip();
    }

    @Test
    void ac14_chunksStayWithinUnitAndLimit() {
        String page1 = koreanSentences(1200);
        String page2 = "둘째 페이지는 짧은 글 삼십 자 정도로 끝난다.";
        List<ChunkDraft> chunks = chunker.chunk(List.of(
                new SourceUnit(1, null, page1, 0, "p.1–10", null),
                new SourceUnit(2, null, page2, 0, "p.1–10", null)));
        assertThat(chunks).allSatisfy(c -> assertThat(c.charCount()).isLessThanOrEqualTo(500));
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().codePointCount(0, c.content().length()))
                .isEqualTo(c.charCount()));
        assertThat(chunks.stream().filter(c -> c.page() == 2)).hasSize(1);
        assertThat(chunks.stream().filter(c -> c.page() == 1)).allSatisfy(c -> assertThat(c.content()).doesNotContain("둘째"));
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).seq()).isEqualTo(i);
        }
    }

    @Test
    void ac15_consecutiveChunksOverlapByFiftyChars() {
        List<String> contents = chunker.chunkUnit(koreanSentences(1200));
        assertThat(contents.size()).isGreaterThanOrEqualTo(3);
        for (int k = 0; k + 1 < contents.size(); k++) {
            String prev = contents.get(k);
            String next = contents.get(k + 1);
            assertThat(next.substring(0, 50)).isEqualTo(prev.substring(prev.length() - 50));
        }
    }

    @Test
    void r6_longParagraphWithoutSentenceBreaksIsHardSplit() {
        String noBreaks = "가".repeat(1300);
        List<String> contents = chunker.chunkUnit(noBreaks);
        assertThat(contents).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
        // 겹침을 빼면 원문 글자 수가 모두 들어 있다.
        int bodyTotal = contents.get(0).length();
        for (int i = 1; i < contents.size(); i++) {
            bodyTotal += contents.get(i).length() - 51;
        }
        assertThat(bodyTotal).isEqualTo(1300);
    }

    @Test
    void r6_shortParagraphsArePackedAndBlankSkipped() {
        List<String> contents = chunker.chunkUnit("첫 문단.\n\n   \n\n둘째 문단.\n\n");
        assertThat(contents).containsExactly("첫 문단.\n둘째 문단.");
        assertThat(chunker.chunkUnit("   \n\n  ")).isEmpty();
    }

    @Test
    void r6_chunksOverTokenLimitAreHalved() {
        Chunker tight = new Chunker(500, 50, 100, s -> s.length());
        List<String> contents = tight.chunkUnit(koreanSentences(400));
        assertThat(contents).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(100));
        assertThat(String.join("", contents)).contains("1번은");
    }

    @Test
    void r6_surrogatePairsAreNotBroken() {
        String emoji = "😀".repeat(600);
        List<String> contents = chunker.chunkUnit(emoji);
        assertThat(contents).allSatisfy(c -> {
            assertThat(c.codePointCount(0, c.length())).isLessThanOrEqualTo(500);
            assertThat(Character.isLowSurrogate(c.charAt(0))).isFalse();
        });
    }
}
