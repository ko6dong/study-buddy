package app.studybuddy.embedding;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * multilingual-e5-small(XLM-RoBERTa SentencePiece Unigram) 토크나이저의 자바 구현.
 * tokenizer.json 의 Unigram 어휘·점수를 읽어 Viterbi 로 나눈다.
 * 정규화는 SentencePiece nmt_nfkc 를 NFKC + 공백 정리로 근사한다.
 */
public final class UnigramTokenizer {

    public static final int BOS = 0;
    public static final int PAD = 1;
    public static final int EOS = 2;
    public static final int UNK = 3;
    private static final char META = '\u2581';
    private static final Pattern WS = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\s]]");

    private final Map<String, Integer> ids;
    private final float[] scores;
    private final int maxPieceLength;
    private final float unkScore;

    UnigramTokenizer(Map<String, Integer> ids, float[] scores) {
        this.ids = ids;
        this.scores = scores;
        int maxLen = 1;
        float min = 0;
        for (Map.Entry<String, Integer> e : ids.entrySet()) {
            maxLen = Math.max(maxLen, e.getKey().length());
            min = Math.min(min, scores[e.getValue()]);
        }
        this.maxPieceLength = Math.min(maxLen, 64);
        this.unkScore = min - 10f;
    }

    public static UnigramTokenizer load(Path tokenizerJson) throws IOException {
        ObjectMapper mapper = JsonMapper.builder().build();
        Map<String, Integer> ids = new HashMap<>(300_000);
        List<Float> scoreList = new ArrayList<>(260_000);
        try (InputStream in = Files.newInputStream(tokenizerJson);
             JsonParser p = mapper.createParser(in)) {
            // model.vocab: [[piece, score], ...] 를 찾을 때까지 스트리밍으로 읽는다.
            boolean inModel = false;
            int depth = 0;
            JsonToken t;
            while ((t = p.nextToken()) != null) {
                if (t == JsonToken.START_OBJECT || t == JsonToken.START_ARRAY) {
                    depth++;
                } else if (t == JsonToken.END_OBJECT || t == JsonToken.END_ARRAY) {
                    depth--;
                } else if (t == JsonToken.PROPERTY_NAME) {
                    String name = p.currentName();
                    if (depth == 1 && "model".equals(name)) {
                        inModel = true;
                    } else if (inModel && depth == 2 && "vocab".equals(name)) {
                        p.nextToken(); // START_ARRAY
                        while (p.nextToken() == JsonToken.START_ARRAY) {
                            p.nextToken();
                            String piece = p.getString();
                            p.nextToken();
                            float score = p.getFloatValue();
                            p.nextToken(); // END_ARRAY
                            ids.putIfAbsent(piece, scoreList.size());
                            scoreList.add(score);
                        }
                        break;
                    }
                }
            }
        }
        if (scoreList.isEmpty()) {
            throw new IOException("tokenizer.json 에서 Unigram 어휘를 찾지 못했습니다.");
        }
        float[] scores = new float[scoreList.size()];
        for (int i = 0; i < scores.length; i++) {
            scores[i] = scoreList.get(i);
        }
        return new UnigramTokenizer(ids, scores);
    }

    /** BOS + 토큰 + EOS. maxLength 를 넘으면 EOS 를 남기고 자른다. */
    public int[] encode(String text, int maxLength) {
        List<Integer> out = new ArrayList<>();
        out.add(BOS);
        String normalized = normalize(text);
        if (!normalized.isEmpty()) {
            for (String word : preTokenize(normalized)) {
                viterbi(word, out);
            }
        }
        if (out.size() > maxLength - 1) {
            out = new ArrayList<>(out.subList(0, maxLength - 1));
        }
        out.add(EOS);
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = out.get(i);
        }
        return arr;
    }

    public int count(String text) {
        return encode(text, Integer.MAX_VALUE).length;
    }

    static String normalize(String text) {
        String n = Normalizer.normalize(text, Normalizer.Form.NFKC);
        n = CONTROL.matcher(n).replaceAll("");
        return WS.matcher(n).replaceAll(" ").strip();
    }

    /** Metaspace(add_prefix_space): 공백을 ▁ 로 바꾸고 ▁ 앞에서 나눈다. */
    static List<String> preTokenize(String normalized) {
        String s = META + normalized.replace(' ', META);
        List<String> words = new ArrayList<>();
        int start = 0;
        for (int i = 1; i < s.length(); i++) {
            if (s.charAt(i) == META) {
                words.add(s.substring(start, i));
                start = i;
            }
        }
        words.add(s.substring(start));
        return words;
    }

    private void viterbi(String word, List<Integer> out) {
        int n = word.length();
        float[] best = new float[n + 1];
        int[] backStart = new int[n + 1];
        int[] backId = new int[n + 1];
        java.util.Arrays.fill(best, Float.NEGATIVE_INFINITY);
        best[0] = 0;
        for (int end = 1; end <= n; end++) {
            int from = Math.max(0, end - maxPieceLength);
            for (int start = from; start < end; start++) {
                if (best[start] == Float.NEGATIVE_INFINITY) {
                    continue;
                }
                Integer id = ids.get(word.substring(start, end));
                if (id != null) {
                    float score = best[start] + scores[id];
                    if (score > best[end]) {
                        best[end] = score;
                        backStart[end] = start;
                        backId[end] = id;
                    }
                }
            }
            if (best[end] == Float.NEGATIVE_INFINITY) {
                // 어휘에 없는 글자: 한 글자(코드 포인트)를 UNK 로
                int start = end - 1;
                if (start > 0 && Character.isLowSurrogate(word.charAt(start)) && Character.isHighSurrogate(word.charAt(start - 1))) {
                    start--;
                }
                if (best[start] != Float.NEGATIVE_INFINITY) {
                    best[end] = best[start] + unkScore;
                    backStart[end] = start;
                    backId[end] = UNK;
                }
            }
        }
        List<Integer> rev = new ArrayList<>();
        int pos = n;
        while (pos > 0) {
            if (best[pos] == Float.NEGATIVE_INFINITY) {
                rev.add(UNK);
                pos--;
                continue;
            }
            int id = backId[pos];
            // 연속 UNK 는 하나로 합친다 (fuse_unk)
            if (!(id == UNK && !rev.isEmpty() && rev.get(rev.size() - 1) == UNK)) {
                rev.add(id);
            }
            pos = backStart[pos];
        }
        for (int i = rev.size() - 1; i >= 0; i--) {
            out.add(rev.get(i));
        }
    }
}
