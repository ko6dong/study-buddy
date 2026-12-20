package app.studybuddy.embedding;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * multilingual-e5-small ONNX 임베딩. 평균 풀링(attention mask) 후 L2 정규화, 384차원.
 * e5 규약에 따라 저장은 "passage: ", 검색은 "query: " 접두어를 붙인다 (R7).
 * 모델은 처음 쓸 때 읽는다(앱 시작을 늦추지 않게).
 */
public class OnnxE5EmbeddingService implements EmbeddingService, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OnnxE5EmbeddingService.class);
    private static final int DIMS = 384;
    private static final int MAX_TOKENS = 512;
    private static final int BATCH = 16;

    private final ModelFiles files;
    private final boolean allowDownload;
    private volatile Loaded loaded;

    private record Loaded(OrtEnvironment env, OrtSession session, UnigramTokenizer tokenizer, boolean needsTokenTypes) {
    }

    public OnnxE5EmbeddingService(ModelFiles files, boolean allowDownload) {
        this.files = files;
        this.allowDownload = allowDownload;
    }

    private Loaded load() {
        Loaded l = loaded;
        if (l != null) {
            return l;
        }
        synchronized (this) {
            if (loaded == null) {
                try {
                    files.ensure(allowDownload);
                    UnigramTokenizer tokenizer = UnigramTokenizer.load(files.tokenizerPath());
                    OrtEnvironment env = OrtEnvironment.getEnvironment();
                    OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                    OrtSession session = env.createSession(files.modelPath().toString(), opts);
                    boolean tokenTypes = session.getInputNames().contains("token_type_ids");
                    loaded = new Loaded(env, session, tokenizer, tokenTypes);
                    log.info("임베딩 모델 준비 완료: {} (inputs={})", ModelFiles.MODEL_ID, session.getInputNames());
                } catch (Exception e) {
                    throw new EmbeddingException("임베딩 모델을 읽지 못했습니다.", e);
                }
            }
            return loaded;
        }
    }

    @Override
    public void warmUp() {
        load();
    }

    @Override
    public List<float[]> embedPassages(List<String> texts) {
        List<String> prefixed = new ArrayList<>(texts.size());
        for (String t : texts) {
            prefixed.add("passage: " + t);
        }
        return embed(prefixed);
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(List.of("query: " + text)).get(0);
    }

    @Override
    public int countPassageTokens(String text) {
        return load().tokenizer().count("passage: " + text);
    }

    @Override
    public int dimensions() {
        return DIMS;
    }

    @Override
    public String modelName() {
        return ModelFiles.MODEL_ID;
    }

    private List<float[]> embed(List<String> texts) {
        Loaded l = load();
        List<float[]> out = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += BATCH) {
            out.addAll(embedBatch(l, texts.subList(from, Math.min(texts.size(), from + BATCH))));
        }
        return out;
    }

    private List<float[]> embedBatch(Loaded l, List<String> texts) {
        int n = texts.size();
        int[][] tokens = new int[n][];
        int maxLen = 0;
        for (int i = 0; i < n; i++) {
            tokens[i] = l.tokenizer().encode(texts.get(i), MAX_TOKENS);
            maxLen = Math.max(maxLen, tokens[i].length);
        }
        long[] ids = new long[n * maxLen];
        long[] mask = new long[n * maxLen];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < maxLen; j++) {
                boolean real = j < tokens[i].length;
                ids[i * maxLen + j] = real ? tokens[i][j] : UnigramTokenizer.PAD;
                mask[i * maxLen + j] = real ? 1 : 0;
            }
        }
        long[] shape = {n, maxLen};
        try (OnnxTensor idT = OnnxTensor.createTensor(l.env(), LongBuffer.wrap(ids), shape);
             OnnxTensor maskT = OnnxTensor.createTensor(l.env(), LongBuffer.wrap(mask), shape);
             OnnxTensor typeT = OnnxTensor.createTensor(l.env(), LongBuffer.wrap(new long[n * maxLen]), shape)) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", idT);
            inputs.put("attention_mask", maskT);
            if (l.needsTokenTypes()) {
                inputs.put("token_type_ids", typeT);
            }
            try (OrtSession.Result result = l.session().run(inputs)) {
                float[][][] hidden = (float[][][]) result.get(0).getValue();
                List<float[]> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    float[] pooled = new float[DIMS];
                    int count = 0;
                    for (int j = 0; j < maxLen; j++) {
                        if (mask[i * maxLen + j] == 1) {
                            float[] h = hidden[i][j];
                            for (int d = 0; d < DIMS; d++) {
                                pooled[d] += h[d];
                            }
                            count++;
                        }
                    }
                    for (int d = 0; d < DIMS; d++) {
                        pooled[d] /= Math.max(count, 1);
                    }
                    out.add(Vectors.l2Normalize(pooled));
                }
                return out;
            }
        } catch (Exception e) {
            throw new EmbeddingException("임베딩 계산 실패", e);
        }
    }

    @Override
    public void close() throws Exception {
        Loaded l = loaded;
        if (l != null) {
            l.session().close();
        }
    }
}
