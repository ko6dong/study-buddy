package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import app.studybuddy.ai.JsonOutput;
import app.studybuddy.ai.ModelInvoker;
import app.studybuddy.ai.PromptBuilder;
import app.studybuddy.ai.Tasks;
import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TextNormalizer;
import app.studybuddy.common.TimeSource;
import app.studybuddy.document.ChunkRepository;
import app.studybuddy.document.ChunkRow;
import app.studybuddy.document.DocumentRow;
import app.studybuddy.generation.CheatsheetModels.Category;
import app.studybuddy.generation.CheatsheetModels.Comparison;
import app.studybuddy.generation.CheatsheetModels.ComparisonRow;
import app.studybuddy.generation.CheatsheetModels.Content;
import app.studybuddy.generation.CheatsheetModels.Definition;
import app.studybuddy.generation.CheatsheetModels.ExpectedQuestion;
import app.studybuddy.generation.CheatsheetModels.Formula;
import app.studybuddy.generation.CheatsheetModels.Pitfall;
import app.studybuddy.generation.CheatsheetModels.Response;
import app.studybuddy.template.Footnotes;
import app.studybuddy.template.MarkdownText;
import app.studybuddy.template.TemplateKind;
import app.studybuddy.template.TemplateRenderer;
import app.studybuddy.template.TemplateService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

/** 족보 생성 (R20, R12, R13, R21, R22). */
@Service
public class CheatsheetService {

    static final String KIND = "CHEATSHEET";
    static final int CHUNKS_PER_CALL = 40;
    static final int MAX_DEFINITIONS = 30;
    static final int MAX_FORMULAS = 20;
    static final int MAX_COMPARISONS = 10;
    static final int MAX_PITFALLS = 20;
    static final int MAX_QUESTIONS = 20;

    private final DocumentInputs inputs;
    private final ChunkRepository chunks;
    private final TemplateService templates;
    private final ModelInvoker model;
    private final GenerationRepository repo;
    private final TimeSource time;
    private final ObjectMapper json;

    public CheatsheetService(DocumentInputs inputs, ChunkRepository chunks, TemplateService templates,
                             ModelInvoker model, GenerationRepository repo, TimeSource time, ObjectMapper json) {
        this.inputs = inputs;
        this.chunks = chunks;
        this.templates = templates;
        this.model = model;
        this.repo = repo;
        this.time = time;
        this.json = json;
    }

    /** 한 묶음의 검증된 결과 */
    record Batch(List<Definition> definitions, List<Formula> formulas, List<Comparison> comparisons,
                 List<Pitfall> pitfalls, List<ExpectedQuestion> expectedQuestions, int dropped) {
    }

    public Response create(CheatsheetModels.CreateRequest req) {
        DocumentInputs.checkShape(req == null ? null : req.documentIds());
        List<DocumentRow> docs = inputs.requireReady(req.documentIds());
        TemplateService.Resolved template = templates.resolve(TemplateKind.CHEATSHEET, req.templateId());

        List<ChunkRow> all = new ArrayList<>();
        for (DocumentRow d : docs) {
            all.addAll(chunks.listAllByDocument(d.id()));
        }
        inputs.checkBudget((all.size() + CHUNKS_PER_CALL - 1) / CHUNKS_PER_CALL, all.size());
        List<Batch> batches = new ArrayList<>();
        for (int from = 0, index = 0; from < all.size(); from += CHUNKS_PER_CALL, index++) {
            List<ChunkRow> batch = all.subList(from, Math.min(all.size(), from + CHUNKS_PER_CALL));
            Tasks.CheatsheetTask task = new Tasks.CheatsheetTask(batch, index);
            batches.add(model.invoke(PromptBuilder.cheatsheet(task), raw -> parse(raw, batch)));
        }
        Content content = merge(batches);
        int dropped = batches.stream().mapToInt(Batch::dropped).sum();

        String title = docs.stream().map(DocumentRow::title).collect(Collectors.joining(", "));
        var now = time.now();
        Map<String, Function<Footnotes, String>> renderers = renderers(content);
        String markdown = TemplateRenderer.render(template.content(), title, now, renderers);
        long id = repo.insert(KIND, null, template.id(), json.writeValueAsString(content), markdown,
                model.mode().name(), model.modelName(), dropped, now, req.documentIds());
        return get(id);
    }

    static Batch parse(String raw, List<ChunkRow> batch) {
        JsonNode root = JsonOutput.parseObject(raw);
        Map<Long, ChunkRow> allowed = batch.stream().collect(Collectors.toMap(ChunkRow::id, Function.identity()));
        int[] dropped = {0};
        List<Definition> defs = new ArrayList<>();
        for (JsonNode n : JsonOutput.requireArray(root, "definitions")) {
            String term = text(n, "term", 200);
            String def = text(n, "definition", 1000);
            if (term == null || def == null) {
                continue; // 필드 길이 위반: 버리되 droppedCount 에는 넣지 않는다 (R19·R20)
            }
            List<Citation> c = CitationValidator.validate(JsonOutput.citations(n), allowed);
            if (c.isEmpty()) {
                dropped[0]++;
            } else {
                defs.add(new Definition(term, def, c));
            }
        }
        List<Formula> formulas = new ArrayList<>();
        for (JsonNode n : JsonOutput.requireArray(root, "formulas")) {
            String name = text(n, "name", 200);
            String formula = text(n, "formula", 1000);
            String desc = optionalText(n, "description", 1000);
            if (name == null || formula == null) {
                continue;
            }
            List<Citation> c = CitationValidator.validate(JsonOutput.citations(n), allowed);
            if (c.isEmpty()) {
                dropped[0]++;
            } else {
                formulas.add(new Formula(name, formula, desc, c));
            }
        }
        List<Comparison> comparisons = new ArrayList<>();
        for (JsonNode n : JsonOutput.requireArray(root, "comparisons")) {
            Comparison cmp = comparison(n, allowed);
            if (cmp == null) {
                dropped[0]++;
            } else {
                comparisons.add(cmp);
            }
        }
        List<Pitfall> pitfalls = new ArrayList<>();
        for (JsonNode n : JsonOutput.requireArray(root, "pitfalls")) {
            String text = text(n, "text", 1000);
            if (text == null) {
                continue;
            }
            List<Citation> c = CitationValidator.validate(JsonOutput.citations(n), allowed);
            if (c.isEmpty()) {
                dropped[0]++;
            } else {
                pitfalls.add(new Pitfall(text, c));
            }
        }
        List<ExpectedQuestion> questions = new ArrayList<>();
        for (JsonNode n : JsonOutput.requireArray(root, "expectedQuestions")) {
            String q = text(n, "question", 500);
            String hint = optionalText(n, "answerHint", 1000);
            if (q == null) {
                continue;
            }
            List<Citation> c = CitationValidator.validate(JsonOutput.citations(n), allowed);
            if (c.isEmpty()) {
                dropped[0]++;
            } else {
                questions.add(new ExpectedQuestion(q, hint, c));
            }
        }
        return new Batch(defs, formulas, comparisons, pitfalls, questions, dropped[0]);
    }

    /** 비교표: concepts 2~4, rows 1~8, 각 row 의 values 개수 = concepts 개수, 근거 1개 이상 (R20). */
    static Comparison comparison(JsonNode n, Map<Long, ChunkRow> allowed) {
        String title = text(n, "title", 200);
        List<String> concepts = JsonOutput.strings(n, "concepts");
        JsonNode rowsNode = n.get("rows");
        if (title == null || concepts == null || concepts.size() < 2 || concepts.size() > 4
                || rowsNode == null || !rowsNode.isArray() || rowsNode.size() < 1 || rowsNode.size() > 8) {
            return null;
        }
        List<ComparisonRow> rows = new ArrayList<>();
        for (JsonNode r : rowsNode) {
            String aspect = text(r, "aspect", 200);
            List<String> values = JsonOutput.strings(r, "values");
            if (aspect == null || values == null || values.size() != concepts.size()) {
                return null;
            }
            rows.add(new ComparisonRow(aspect, values.stream().map(String::strip).toList()));
        }
        List<Citation> c = CitationValidator.validate(JsonOutput.citations(n), allowed);
        if (c.isEmpty()) {
            return null;
        }
        return new Comparison(title, concepts.stream().map(String::strip).toList(), rows, c);
    }

    /** 묶음 결과를 순서대로 합치고, 정규화 키로 먼저 나온 것만 남긴 뒤 최대 개수로 자른다 (R20). */
    static Content merge(List<Batch> batches) {
        List<Definition> defs = dedupe(batches.stream().flatMap(b -> b.definitions().stream()).toList(),
                d -> TextNormalizer.citation(d.term()), MAX_DEFINITIONS);
        List<Formula> formulas = dedupe(batches.stream().flatMap(b -> b.formulas().stream()).toList(),
                f -> TextNormalizer.citation(f.name()), MAX_FORMULAS);
        List<Comparison> comparisons = dedupe(batches.stream().flatMap(b -> b.comparisons().stream()).toList(),
                c -> c.concepts().stream().map(TextNormalizer::citation).sorted().collect(Collectors.joining("\u0000")),
                MAX_COMPARISONS);
        List<Pitfall> pitfalls = dedupe(batches.stream().flatMap(b -> b.pitfalls().stream()).toList(),
                p -> TextNormalizer.citation(p.text()), MAX_PITFALLS);
        List<ExpectedQuestion> questions = dedupe(batches.stream().flatMap(b -> b.expectedQuestions().stream()).toList(),
                q -> TextNormalizer.citation(q.question()), MAX_QUESTIONS);
        return new Content(Category.of(defs), Category.of(formulas), Category.of(comparisons),
                Category.of(pitfalls), Category.of(questions));
    }

    static <T> List<T> dedupe(List<T> items, Function<T, String> key, int max) {
        Set<String> seen = new HashSet<>();
        List<T> out = new ArrayList<>();
        for (T item : items) {
            if (seen.add(key.apply(item))) {
                out.add(item);
            }
        }
        return out.size() > max ? out.subList(0, max) : out;
    }

    static Map<String, Function<Footnotes, String>> renderers(Content c) {
        Map<String, Function<Footnotes, String>> m = new LinkedHashMap<>();
        m.put("definitions", fn -> lines(c.definitions(), d -> "- **" + MarkdownText.inline(d.term()) + "**: "
                + MarkdownText.inline(d.definition()) + fn.refs(d.citations())));
        m.put("formulas", fn -> lines(c.formulas(), f -> "- **" + MarkdownText.inline(f.name()) + "**: `"
                + MarkdownText.inline(f.formula()).replace("`", "'") + "`"
                + (f.description() == null ? "" : " — " + MarkdownText.inline(f.description()))
                + fn.refs(f.citations())));
        m.put("comparisons", fn -> lines(c.comparisons(), t -> table(t, fn)));
        m.put("pitfalls", fn -> lines(c.pitfalls(), p -> "- " + MarkdownText.inline(p.text()) + fn.refs(p.citations())));
        m.put("expectedQuestions", fn -> lines(c.expectedQuestions(), q -> "- Q. " + MarkdownText.inline(q.question())
                + (q.answerHint() == null ? "" : " — 힌트: " + MarkdownText.inline(q.answerHint()))
                + fn.refs(q.citations())));
        return m;
    }

    private static <T> String lines(Category<T> cat, Function<T, String> line) {
        if (cat.notFoundInSource()) {
            return SummaryService.NOT_IN_SOURCE;
        }
        return cat.items().stream().map(line).collect(Collectors.joining("\n"));
    }

    private static String table(Comparison t, Footnotes fn) {
        StringBuilder sb = new StringBuilder();
        sb.append("### ").append(MarkdownText.inline(t.title())).append(fn.refs(t.citations())).append("\n\n");
        sb.append("| 항목 |");
        t.concepts().forEach(c -> sb.append(' ').append(MarkdownText.cell(c)).append(" |"));
        sb.append("\n|---|");
        t.concepts().forEach(c -> sb.append("---|"));
        for (ComparisonRow r : t.rows()) {
            sb.append("\n| ").append(MarkdownText.cell(r.aspect())).append(" |");
            r.values().forEach(v -> sb.append(' ').append(MarkdownText.cell(v)).append(" |"));
        }
        return sb.append('\n').toString();
    }

    private static String text(JsonNode n, String field, int max) {
        String s = JsonOutput.string(n, field);
        if (s == null) {
            return null;
        }
        s = s.strip();
        int len = TextNormalizer.length(s);
        return len < 1 || len > max ? null : s;
    }

    private static String optionalText(JsonNode n, String field, int max) {
        String s = text(n, field, max);
        return s;
    }

    public Response get(long id) {
        return toResponse(repo.find(KIND, id)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.CHEATSHEET_NOT_FOUND, "족보", id)));
    }

    public PageResponse<Response> list(Long documentId, int page, int size) {
        PageResponse.validate(page, size);
        List<Response> items = repo.list(KIND, documentId, page, size).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, page, size, repo.count(KIND, documentId));
    }

    public void delete(long id) {
        if (!repo.delete(KIND, id)) {
            throw ApiException.notFound(ErrorCode.CHEATSHEET_NOT_FOUND, "족보", id);
        }
    }

    private Response toResponse(GenerationRepository.Row r) {
        Content c = json.readValue(r.contentJson(), Content.class);
        return new Response(r.id(), r.kind(), r.documentIds(), r.templateId(), r.modelMode(), r.droppedCount(),
                c.definitions(), c.formulas(), c.comparisons(), c.pitfalls(), c.expectedQuestions(), r.markdown(),
                time.toZone(r.createdAt()));
    }
}
