package app.studybuddy.generation;

import java.util.List;
import java.util.Map;

import app.studybuddy.ai.JsonOutput.CitationInput;
import app.studybuddy.document.ChunkRow;
import org.junit.jupiter.api.Test;

import static app.studybuddy.support.Chunks.chunk;
import static org.assertj.core.api.Assertions.assertThat;

class CitationValidatorTest {

    private final ChunkRow c = chunk(5012, "교착상태는  상호 배제, 점유 대기, 비선점, 순환 대기가 모두 성립할 때 발생한다. " + "가".repeat(250),
            17, null);
    private final Map<Long, ChunkRow> allowed = Map.of(5012L, c);

    @Test
    void ac24_unknownChunkIsDropped() {
        assertThat(CitationValidator.validate(List.of(new CitationInput(9999L, "교착상태는 상호 배제")), allowed)).isEmpty();
    }

    @Test
    void ac25_whitespaceNormalizedQuotePasses_inventedQuoteDropped() {
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "교착상태는 상호 배제")), allowed)).hasSize(1);
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "교착상태는 항상 발생")), allowed)).isEmpty();
    }

    @Test
    void ac26_serverFillsSnapshotFromDb() {
        Citation out = CitationValidator.validate(List.of(new CitationInput(5012L, "점유 대기, 비선점")), allowed).get(0);
        assertThat(out.page()).isEqualTo(17);
        assertThat(out.documentId()).isEqualTo(12);
        assertThat(out.documentTitle()).isEqualTo("운영체제 3장");
    }

    @Test
    void ac27_quoteLengthBounds() {
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "교착상태")), allowed)).isEmpty();
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "교착상태는")), allowed)).hasSize(1);
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "가".repeat(200))), allowed)).hasSize(1);
        assertThat(CitationValidator.validate(List.of(new CitationInput(5012L, "가".repeat(201))), allowed)).isEmpty();
    }

    @Test
    void r12_malformedEntriesAreDropped() {
        assertThat(CitationValidator.validate(List.of(new CitationInput(null, "교착상태는"), new CitationInput(5012L, null)),
                allowed)).isEmpty();
    }
}
