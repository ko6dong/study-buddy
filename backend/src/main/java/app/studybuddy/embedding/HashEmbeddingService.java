package app.studybuddy.embedding;

import java.util.ArrayList;
import java.util.List;

import app.studybuddy.common.TextNormalizer;

/**
 * 테스트 전용 가짜 임베딩 (provider=hash). 글자 2-gram 을 해시해 384차원에 더한 뒤 L2 정규화한다.
 * 의미 검색이 아니므로 운영에서는 쓰지 않는다. 모델 파일 없이 결정적으로 동작한다.
 */
public class HashEmbeddingService implements EmbeddingService {

    private static final int DIMS = 384;

    @Override
    public List<float[]> embedPassages(List<String> texts) {
        List<float[]> out = new ArrayList<>();
        for (String t : texts) {
            out.add(vector(t));
        }
        return out;
    }

    @Override
    public float[] embedQuery(String text) {
        return vector(text);
    }

    @Override
    public int countPassageTokens(String text) {
        // 대략 글자 수 + 특수 토큰. 테스트에서 512토큰 분할을 흉내낼 때만 의미가 있다.
        return text.codePointCount(0, text.length()) / 2 + 4;
    }

    @Override
    public int dimensions() {
        return DIMS;
    }

    @Override
    public String modelName() {
        return "hash-test-embedding";
    }

    static float[] vector(String text) {
        String s = TextNormalizer.answer(text);
        float[] v = new float[DIMS];
        int[] cps = s.codePoints().toArray();
        for (int i = 0; i + 1 < cps.length; i++) {
            int h = (cps[i] * 31 + cps[i + 1]) * 0x9E3779B1;
            v[Math.floorMod(h, DIMS)] += 1f;
        }
        if (cps.length == 1) {
            v[Math.floorMod(cps[0] * 0x9E3779B1, DIMS)] += 1f;
        }
        return Vectors.l2Normalize(v);
    }
}
