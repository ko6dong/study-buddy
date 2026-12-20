package app.studybuddy.quiz;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import app.studybuddy.ai.JsonOutput;
import app.studybuddy.ai.ModelInvoker;
import app.studybuddy.ai.ModelOutputException;
import app.studybuddy.ai.PromptBuilder;
import app.studybuddy.ai.Tasks;
import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.FieldErrors;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TextNormalizer;
import app.studybuddy.common.TimeSource;
import app.studybuddy.document.ChunkRepository;
import app.studybuddy.document.ChunkRow;
import app.studybuddy.document.DocumentRow;
import app.studybuddy.generation.Citation;
import app.studybuddy.generation.CitationValidator;
import app.studybuddy.generation.DocumentInputs;
import app.studybuddy.quiz.QuizModels.QuestionView;
import app.studybuddy.quiz.QuizModels.QuizResponse;
import app.studybuddy.quiz.QuizModels.RubricItem;
import app.studybuddy.search.SearchService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

/** 연습문제 생성·검증 (R23~R31). */
@Service
public class QuizService {

    static final int MAX_CHUNKS = 20;
    static final int MAX_ROUNDS = 3;

    private final DocumentInputs inputs;
    private final ChunkRepository chunks;
    private final SearchService search;
    private final ModelInvoker model;
    private final QuizRepository repo;
    private final OptionShuffler shuffler;
    private final TimeSource time;
    private final ObjectMapper json;

    public QuizService(DocumentInputs inputs, ChunkRepository chunks, SearchService search, ModelInvoker model,
                       QuizRepository repo, OptionShuffler shuffler, TimeSource time, ObjectMapper json) {
        this.inputs = inputs;
        this.chunks = chunks;
        this.search = search;
        this.model = model;
        this.repo = repo;
        this.shuffler = shuffler;
        this.time = time;
        this.json = json;
    }

    public QuizResponse create(QuizModels.CreateRequest req) {
        validate(req);
        List<DocumentRow> docs = inputs.requireReady(req.documentIds());
        String topic = req.topic() == null ? null : req.topic().strip();
        List<ChunkRow> selected = selectChunks(docs, topic);
        Map<Long, ChunkRow> allowed = selected.stream()
                .collect(Collectors.toMap(ChunkRow::id, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        int count = req.count();
        Set<QuestionType> allowedTypes = new LinkedHashSet<>(req.types());
        Map<DiscardReason, Integer> reasons = new EnumMap<>(DiscardReason.class);
        for (DiscardReason r : DiscardReason.values()) {
            reasons.put(r, 0);
        }
        List<Candidate> accepted = new ArrayList<>();
        Set<String> acceptedStems = new HashSet<>();
        int cursor = 0;
        for (int round = 0; round < MAX_ROUNDS && accepted.size() < count; round++) {
            Map<QuestionType, Integer> byType = new EnumMap<>(QuestionType.class);
            accepted.forEach(c -> byType.merge(c.type(), 1, Integer::sum));
            List<QuestionType> seq = TypeAllocation.sequence(req.types(), count, byType, count - accepted.size());
            Tasks.QuizTask task = new Tasks.QuizTask(selected, seq.stream().map(Enum::name).toList(),
                    req.difficulty().name(), topic, cursor);
            cursor += seq.size();
            List<JsonNode> raw = model.invoke(PromptBuilder.quiz(task), CandidateParser::questions);
            for (JsonNode node : raw) {
                Optional<Candidate> parsed = CandidateParser.parse(node, allowedTypes);
                if (parsed.isEmpty()) {
                    reasons.merge(DiscardReason.STRUCTURE, 1, Integer::sum);
                    continue;
                }
                Candidate c = parsed.get();
                List<Citation> valid = CitationValidator.validate(c.rawCitations(), allowed);
                if (valid.isEmpty()) {
                    reasons.merge(DiscardReason.CITATION, 1, Integer::sum);
                    continue;
                }
                c = c.withCitations(valid);
                // 판정 순서: 구조 → 근거 → 중복 → 검증기 (명세 R29). 중복 후보에는 검증기 호출을 쓰지 않는다.
                String norm = TextNormalizer.answer(c.stem());
                if (acceptedStems.contains(norm)) {
                    reasons.merge(DiscardReason.DUPLICATE, 1, Integer::sum);
                    continue;
                }
                if (!verify(c, allowed)) {
                    reasons.merge(DiscardReason.NOT_SUPPORTED, 1, Integer::sum);
                    continue;
                }
                acceptedStems.add(norm);
                accepted.add(c);
            }
        }
        Map<String, Integer> reasonMap = new LinkedHashMap<>();
        reasons.forEach((k, v) -> reasonMap.put(k.name(), v));
        int discarded = reasons.values().stream().mapToInt(Integer::intValue).sum();
        if (accepted.isEmpty()) {
            throw new ApiException(ErrorCode.NO_VALID_QUESTIONS, "검증을 통과한 문제가 없습니다. 자료나 조건을 바꿔 다시 시도하세요.",
                    Map.of("discardReasons", reasonMap));
        }
        List<Candidate> finalList = accepted.size() > count ? accepted.subList(0, count) : accepted;
        List<QuizRepository.NewQuestion> rows = new ArrayList<>();
        for (int i = 0; i < finalList.size(); i++) {
            rows.add(toRow(i + 1, shuffle(finalList.get(i)), req.difficulty()));
        }
        long id = repo.insertQuiz(req.difficulty().name(), req.types().stream().map(Enum::name).toList(), topic,
                count, rows.size(), discarded, json.writeValueAsString(reasonMap), model.mode().name(),
                model.modelName(), time.now(), req.documentIds(), rows);
        return get(id);
    }

    private static void validate(QuizModels.CreateRequest req) {
        FieldErrors e = new FieldErrors();
        if (req == null) {
            throw FieldErrors.single("body", "요청 본문이 필요합니다.");
        }
        if (req.types() == null || req.types().isEmpty() || req.types().size() > 3 || req.types().stream().anyMatch(java.util.Objects::isNull)) {
            e.add("types", "MULTIPLE_CHOICE, SHORT_ANSWER, ESSAY 중 1~3개여야 합니다.");
        } else if (new HashSet<>(req.types()).size() != req.types().size()) {
            e.add("types", "중복 없이 넣어야 합니다.");
        }
        e.check(req.difficulty() != null, "difficulty", "EASY, NORMAL, HARD 중 하나여야 합니다.");
        e.check(req.count() != null && req.count() >= 1 && req.count() <= 20, "count", "1~20 사이여야 합니다.");
        if (req.topic() != null) {
            String t = req.topic().strip();
            e.check(!t.isEmpty() && t.codePointCount(0, t.length()) <= 200, "topic", "공백 제외 1자 이상 200자 이하여야 합니다.");
        }
        e.throwIfAny();
        DocumentInputs.checkShape(req.documentIds());
    }

    /** R24: topic 이 있으면 검색, 없으면 전체 청크에서 균등 간격으로 최대 20개. */
    List<ChunkRow> selectChunks(List<DocumentRow> docs, String topic) {
        List<Long> ids = docs.stream().map(DocumentRow::id).toList();
        if (topic != null) {
            List<ChunkRow> found = search.raw(topic, ids, MAX_CHUNKS).stream().map(ChunkRepository.Scored::chunk).toList();
            if (found.isEmpty()) {
                throw new ApiException(ErrorCode.NOT_IN_SOURCE, "자료에 없음: 주제와 관련된 내용을 자료에서 찾지 못했습니다.",
                        Map.of("topic", topic));
            }
            return found;
        }
        List<ChunkRow> all = new ArrayList<>();
        for (Long id : ids) {
            all.addAll(chunks.listAllByDocument(id));
        }
        return evenlySpaced(all, MAX_CHUNKS);
    }

    static <T> List<T> evenlySpaced(List<T> all, int max) {
        int n = all.size();
        int k = Math.min(n, max);
        List<T> out = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            out.add(all.get((int) ((long) i * n / k)));
        }
        return out;
    }

    /** R28: 검증기 1회. SUPPORTED 만 통과. */
    private boolean verify(Candidate c, Map<Long, ChunkRow> allowed) {
        List<ChunkRow> cited = c.citations().stream().map(Citation::chunkId).distinct().map(allowed::get).toList();
        Tasks.VerifyTask task = new Tasks.VerifyTask(c.type().name(), c.stem(), c.options(), c.correctIndex(),
                c.answerText(), cited);
        String verdict = model.invoke(PromptBuilder.verify(task), raw -> {
            JsonNode root = JsonOutput.parseObject(raw);
            String v = JsonOutput.string(root, "verdict");
            if (v == null || !Set.of("SUPPORTED", "NOT_SUPPORTED", "AMBIGUOUS").contains(v)) {
                throw new ModelOutputException("invalid verdict");
            }
            return v;
        });
        return "SUPPORTED".equals(verdict);
    }

    /** R30: 서버가 보기 순서를 섞고 correctIndex 를 맞춘다. */
    Candidate shuffle(Candidate c) {
        if (c.type() != QuestionType.MULTIPLE_CHOICE) {
            return c;
        }
        int[] p = shuffler.permutation(c.options().size());
        List<String> opts = new ArrayList<>();
        int newCorrect = -1;
        for (int i = 0; i < p.length; i++) {
            opts.add(c.options().get(p[i]));
            if (p[i] == c.correctIndex()) {
                newCorrect = i;
            }
        }
        return c.withOptions(opts, newCorrect);
    }

    private QuizRepository.NewQuestion toRow(int seq, Candidate c, Difficulty difficulty) {
        Map<String, Object> answer = new LinkedHashMap<>();
        switch (c.type()) {
            case MULTIPLE_CHOICE -> answer.put("correctIndex", c.correctIndex());
            case SHORT_ANSWER -> {
                answer.put("text", c.answer());
                answer.put("acceptedAnswers", c.acceptedAnswers());
            }
            case ESSAY -> answer.put("modelAnswer", c.modelAnswer());
        }
        return new QuizRepository.NewQuestion(seq, c.type().name(), difficulty.name(), c.stem(),
                TextNormalizer.answer(c.stem()),
                c.options() == null ? null : json.writeValueAsString(c.options()),
                json.writeValueAsString(answer),
                c.rubric() == null ? null : json.writeValueAsString(c.rubric()),
                c.explanation(), json.writeValueAsString(c.citations()));
    }

    public QuizResponse get(long id) {
        QuizRepository.QuizRow q = repo.findQuiz(id)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.QUIZ_NOT_FOUND, "퀴즈", id));
        Map<String, Integer> stored = json.readValue(q.discardReasonsJson(), new TypeReference<Map<String, Integer>>() {
        });
        // JSONB 는 키 순서를 바꾸므로 명세 순서(STRUCTURE, CITATION, NOT_SUPPORTED, DUPLICATE)로 다시 맞춘다.
        Map<String, Integer> reasons = new LinkedHashMap<>();
        for (DiscardReason r : DiscardReason.values()) {
            reasons.put(r.name(), stored.getOrDefault(r.name(), 0));
        }
        List<QuestionView> questions = repo.questionsOf(id).stream().map(this::view).toList();
        return new QuizResponse(q.id(), q.documentIds(), q.difficulty(), q.topic(), q.requestedCount(),
                q.createdCount(), q.discardedCount(), reasons, q.modelMode(), questions, time.toZone(q.createdAt()));
    }

    public PageResponse<QuizResponse> list(int page, int size) {
        PageResponse.validate(page, size);
        List<QuizResponse> items = repo.listQuizzes(page, size).stream().map(q -> get(q.id())).toList();
        return new PageResponse<>(items, page, size, repo.countQuizzes());
    }

    public void delete(long id) {
        if (!repo.deleteQuiz(id)) {
            throw ApiException.notFound(ErrorCode.QUIZ_NOT_FOUND, "퀴즈", id);
        }
    }

    public QuestionView question(long id) {
        return view(repo.findQuestion(id)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.QUESTION_NOT_FOUND, "문제", id)));
    }

    /** R31: 정답·acceptedAnswers·모범답안·해설·근거 없음. 서술형 rubric 은 보인다. */
    public QuestionView view(QuizRepository.QuestionRow r) {
        List<String> options = r.optionsJson() == null ? null
                : json.readValue(r.optionsJson(), new TypeReference<List<String>>() {
                });
        List<RubricItem> rubric = r.rubricJson() == null ? null
                : json.readValue(r.rubricJson(), new TypeReference<List<RubricItem>>() {
                });
        return new QuestionView(r.id(), r.seq(), r.type(), r.difficulty(), r.stem(), options, rubric);
    }
}
