package app.studybuddy.embedding;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 실제 multilingual-e5-small(ONNX) 검사. 모델 캐시(~/.study-buddy/models)가 있을 때만 돈다(내려받지 않음).
 * AC16 의 차원·노름, AC17/AC44 의 점수 경향(기본 min-score 0.85 기준)을 확인한다.
 */
@EnabledIf("modelPresent")
class RealEmbeddingIntegrationTest {

    static ModelFiles files() {
        return new ModelFiles(Path.of(System.getProperty("user.home"), ".study-buddy", "models"));
    }

    static boolean modelPresent() {
        return files().present();
    }

    private static final OnnxE5EmbeddingService E5 = new OnnxE5EmbeddingService(files(), false);

    private static double cos(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) {
            s += a[i] * b[i];
        }
        return s;
    }

    @Test
    void ac16_dimensionsAndNorm() {
        float[] v = E5.embedPassages(List.of("교착상태는 순환 대기가 있을 때 생긴다.")).get(0);
        assertThat(v).hasSize(384);
        double norm = Math.sqrt(cos(v, v));
        assertThat(norm).isCloseTo(1.0, within(0.001));
    }

    @Test
    void tokenizerMatchesXlmRobertaSpecialTokens() throws Exception {
        UnigramTokenizer tok = UnigramTokenizer.load(files().tokenizerPath());
        int[] ids = tok.encode("query: 교착상태", 512);
        assertThat(ids[0]).isEqualTo(UnigramTokenizer.BOS);
        assertThat(ids[ids.length - 1]).isEqualTo(UnigramTokenizer.EOS);
        assertThat(ids).doesNotContain(UnigramTokenizer.UNK);
        assertThat(tok.encode("가".repeat(2000), 512)).hasSize(512);
    }

    @Test
    void ac17_ac44_relevantScoresHigherThanUnrelated() {
        List<float[]> passages = E5.embedPassages(List.of(
                "교착상태는 상호 배제, 점유 대기, 비선점, 순환 대기가 모두 성립할 때 발생한다.",
                "라운드 로빈은 각 프로세스에 같은 시간 할당량을 주는 선점형 스케줄링이다."));
        float[] q = E5.embedQuery("교착상태 발생 조건");
        double relevant = cos(q, passages.get(0));
        double other = cos(q, passages.get(1));
        assertThat(relevant).isGreaterThan(other).isGreaterThanOrEqualTo(0.85);
        double quantum = cos(E5.embedQuery("양자역학"), passages.get(0));
        assertThat(quantum).isLessThan(0.85);
    }
}
