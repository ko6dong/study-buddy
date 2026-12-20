package app.studybuddy.ai;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import app.studybuddy.common.Sentences;
import app.studybuddy.common.TextNormalizer;
import app.studybuddy.document.ChunkRow;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 결정적 가짜 모델 (R17). 난수·시각·네트워크를 쓰지 않고, 같은 입력에는 같은 JSON 을 낸다.
 * 출력은 실제 모델과 같은 스키마라서 검증·저장 경로를 그대로 탄다.
 */
public class FakeChatGateway implements ChatGateway {

    static final String SHORT_ANSWER_PREFIX = "빈칸에 들어갈 말은? ";
    static final String ESSAY_PREFIX = "다음 내용을 설명하시오: ";
    private static final Pattern EDGE_PUNCT = Pattern.compile("^[\\p{P}\\p{S}]+|[\\p{P}\\p{S}]+$");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public String call(ModelRequest request) {
        ObjectNode out = switch (request.task()) {
            case Tasks.SummaryTask t -> summary(t);
            case Tasks.CheatsheetTask t -> cheatsheet(t);
            case Tasks.QuizTask t -> quiz(t);
            case Tasks.VerifyTask t -> verify(t);
            case Tasks.GradeTask t -> grade(t);
            default -> throw new ModelCallException("unknown task", null);
        };
        return JSON.writeValueAsString(out);
    }

    @Override
    public ModelMode mode() {
        return ModelMode.FAKE;
    }

    @Override
    public String modelName() {
        return null;
    }

    // ---- 요약: 섹션마다 앞 청크부터 첫 문장 (ONE_PAGE 1개, DETAILED 최대 3개) ----

    private ObjectNode summary(Tasks.SummaryTask t) {
        int limit = ("DETAILED".equals(t.mode()) ? 3 : 1) - t.alreadyProduced();
        ObjectNode root = JSON.createObjectNode();
        ArrayNode statements = root.putArray("statements");
        for (ChunkRow c : t.chunks()) {
            if (statements.size() >= limit) {
                break;
            }
            String s = Sentences.first(c.content());
            if (TextNormalizer.length(s) < 5) {
                continue;
            }
            ObjectNode st = statements.addObject();
            st.put("text", s);
            citation(st.putArray("citations"), c, s);
        }
        return root;
    }

    // ---- 족보: definitions 만, 앞 청크 최대 3개 ----

    private ObjectNode cheatsheet(Tasks.CheatsheetTask t) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode defs = root.putArray("definitions");
        if (t.batchIndex() == 0) {
            for (ChunkRow c : t.chunks().subList(0, Math.min(3, t.chunks().size()))) {
                String s = Sentences.first(c.content());
                List<String> words = words(s);
                if (words.isEmpty()) {
                    continue;
                }
                ObjectNode d = defs.addObject();
                d.put("term", words.get(0));
                d.put("definition", s);
                citation(d.putArray("citations"), c, s);
            }
        }
        root.putArray("formulas");
        root.putArray("comparisons");
        root.putArray("pitfalls");
        root.putArray("expectedQuestions");
        return root;
    }

    // ---- 문제 후보: 청크를 차례로 하나씩 ----

    private ObjectNode quiz(Tasks.QuizTask t) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode qs = root.putArray("questions");
        if (t.chunks().isEmpty()) {
            return root;
        }
        for (int i = 0; i < t.types().size(); i++) {
            ChunkRow c = t.chunks().get((t.cursor() + i) % t.chunks().size());
            String type = t.types().get(i);
            String sentence = Sentences.first(c.content());
            String answer = longestWord(sentence);
            ObjectNode q = qs.addObject();
            q.put("type", type);
            switch (type) {
                case "SHORT_ANSWER", "MULTIPLE_CHOICE" -> {
                    String blanked = answer.isEmpty() ? sentence : sentence.replaceFirst(Pattern.quote(answer), "____");
                    q.put("stem", SHORT_ANSWER_PREFIX + blanked);
                    if (type.equals("SHORT_ANSWER")) {
                        q.put("answer", answer);
                        q.putArray("acceptedAnswers");
                    } else {
                        ArrayNode opts = q.putArray("options");
                        opts.add(answer);
                        for (String d : distractors(c.content(), answer)) {
                            opts.add(d);
                        }
                        q.put("correctIndex", 0);
                    }
                }
                default -> {
                    q.put("stem", ESSAY_PREFIX + firstChars(sentence, 30));
                    q.put("modelAnswer", sentence);
                    ArrayNode rubric = q.putArray("rubric");
                    rubric.addObject().put("criterion", "내용 정확성").put("points", 6);
                    rubric.addObject().put("criterion", "핵심어 포함").put("points", 4);
                }
            }
            q.put("explanation", "근거: " + sentence);
            citation(q.putArray("citations"), c, sentence);
        }
        return root;
    }

    // ---- 검증기: 정규화한 정답이 근거 청크 원문에 들어 있으면 SUPPORTED ----

    private ObjectNode verify(Tasks.VerifyTask t) {
        String answer = TextNormalizer.answer(t.answerText());
        boolean supported = !answer.isEmpty() && t.chunks().stream()
                .anyMatch(c -> TextNormalizer.answer(c.content()).contains(answer));
        ObjectNode root = JSON.createObjectNode();
        root.put("verdict", supported ? "SUPPORTED" : "NOT_SUPPORTED");
        root.put("reason", supported ? "정답이 근거 원문에 있습니다." : "정답을 근거 원문에서 찾지 못했습니다.");
        return root;
    }

    // ---- 서술형 채점: 모범답안의 2자 이상 어절 중 답안에 포함된 비율 ----

    private ObjectNode grade(Tasks.GradeTask t) {
        List<String> keywords = words(t.modelAnswer());
        String answer = TextNormalizer.answer(t.answer());
        long hit = keywords.stream().filter(k -> answer.contains(TextNormalizer.answer(k))).count();
        BigDecimal r = keywords.isEmpty() ? BigDecimal.ZERO
                : BigDecimal.valueOf(hit).divide(BigDecimal.valueOf(keywords.size()), 10, RoundingMode.HALF_UP);
        ObjectNode root = JSON.createObjectNode();
        ArrayNode criteria = root.putArray("criteria");
        for (Tasks.RubricItem item : t.rubric()) {
            int score = BigDecimal.valueOf(item.points()).multiply(r).setScale(0, RoundingMode.HALF_UP).intValue();
            criteria.addObject()
                    .put("score", score)
                    .put("feedback", "모범답안 핵심어 " + keywords.size() + "개 중 " + hit + "개가 답안에 있습니다.");
        }
        return root;
    }

    // ---- 도우미 ----

    private static void citation(ArrayNode arr, ChunkRow c, String quote) {
        arr.addObject().put("chunkId", c.id()).put("quote", quote);
    }

    /** 앞뒤 문장부호를 뗀 2자 이상 어절 (나온 순서). */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        for (String raw : text.strip().split("\\s+")) {
            String w = EDGE_PUNCT.matcher(raw).replaceAll("");
            if (TextNormalizer.length(w) >= 2) {
                out.add(w);
            }
        }
        return out;
    }

    /** 가장 긴 어절(2자 이상, 같으면 앞의 것). 없으면 빈 문자열. */
    static String longestWord(String sentence) {
        String best = "";
        for (String w : words(sentence)) {
            if (TextNormalizer.length(w) > TextNormalizer.length(best)) {
                best = w;
            }
        }
        return best;
    }

    /** 같은 청크에서 길이순으로 정답 다음 어절 3개 (서로 다름). */
    static List<String> distractors(String content, String answer) {
        Set<String> unique = new LinkedHashSet<>(words(content));
        List<String> sorted = new ArrayList<>(unique);
        sorted.sort(Comparator.comparingInt(TextNormalizer::length).reversed());
        int start = sorted.indexOf(answer);
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        seen.add(TextNormalizer.answer(answer));
        for (int i = start + 1; i < sorted.size() && out.size() < 3; i++) {
            String w = sorted.get(i);
            if (seen.add(TextNormalizer.answer(w))) {
                out.add(w);
            }
        }
        return out;
    }

    private static String firstChars(String s, int n) {
        return s.codePointCount(0, s.length()) <= n ? s : s.substring(0, s.offsetByCodePoints(0, n));
    }
}
