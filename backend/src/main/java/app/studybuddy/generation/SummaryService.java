package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import app.studybuddy.ai.JsonOutput;
import app.studybuddy.ai.ModelInvoker;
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
import app.studybuddy.generation.SummaryModels.Content;
import app.studybuddy.generation.SummaryModels.Mode;
import app.studybuddy.generation.SummaryModels.Response;
import app.studybuddy.generation.SummaryModels.Section;
import app.studybuddy.generation.SummaryModels.SourceRange;
import app.studybuddy.generation.SummaryModels.Statement;
import app.studybuddy.template.Footnotes;
import app.studybuddy.template.MarkdownText;
import app.studybuddy.template.TemplateKind;
import app.studybuddy.template.TemplateRenderer;
import app.studybuddy.template.TemplateService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

/** 요약본 생성 (R17~R19, R12, R13). */
@Service
public class SummaryService {

    static final String KIND = "SUMMARY";
    static final int CHUNKS_PER_CALL = 40;
    static final int ONE_PAGE_PER_SECTION = 3;
    static final int ONE_PAGE_TOTAL = 30;
    static final int DETAILED_PER_SECTION = 15;
    static final String NOT_IN_SOURCE = "자료에 없음";

    private final DocumentInputs inputs;
    private final ChunkRepository chunks;
    private final TemplateService templates;
    private final ModelInvoker model;
    private final GenerationRepository repo;
    private final TimeSource time;
    private final ObjectMapper json;

    public SummaryService(DocumentInputs inputs, ChunkRepository chunks, TemplateService templates, ModelInvoker model,
                          GenerationRepository repo, TimeSource time, ObjectMapper json) {
        this.inputs = inputs;
        this.chunks = chunks;
        this.templates = templates;
        this.model = model;
        this.repo = repo;
        this.time = time;
        this.json = json;
    }

    public Response create(SummaryModels.CreateRequest req) {
        new FieldErrors()
                .check(req != null && req.mode() != null, "mode", "ONE_PAGE 또는 DETAILED 이어야 합니다.")
                .throwIfAny();
        DocumentInputs.checkShape(req.documentIds());
        List<DocumentRow> docs = inputs.requireReady(req.documentIds());
        TemplateService.Resolved template = templates.resolve(TemplateKind.SUMMARY, req.templateId());
        Mode mode = req.mode();
        int perSection = mode == Mode.ONE_PAGE ? ONE_PAGE_PER_SECTION : DETAILED_PER_SECTION;

        // 모델을 부르기 전에 호출 수·청크 수를 센다 (비용 상한).
        Map<Long, Map<Integer, List<ChunkRow>>> byDoc = new LinkedHashMap<>();
        int plannedCalls = 0;
        int chunkCount = 0;
        for (DocumentRow doc : docs) {
            Map<Integer, List<ChunkRow>> bySection = chunks.listAllByDocument(doc.id()).stream()
                    .collect(Collectors.groupingBy(ChunkRow::sectionSeq, LinkedHashMap::new, Collectors.toList()));
            byDoc.put(doc.id(), bySection);
            for (List<ChunkRow> sectionChunks : bySection.values()) {
                plannedCalls += (sectionChunks.size() + CHUNKS_PER_CALL - 1) / CHUNKS_PER_CALL;
                chunkCount += sectionChunks.size();
            }
        }
        inputs.checkBudget(plannedCalls, chunkCount);

        List<Section> sections = new ArrayList<>();
        int dropped = 0;
        for (DocumentRow doc : docs) {
            Map<Integer, List<ChunkRow>> bySection = byDoc.get(doc.id());
            for (List<ChunkRow> sectionChunks : bySection.values()) {
                String title = sectionChunks.get(0).sectionTitle();
                List<Statement> statements = new ArrayList<>();
                for (int from = 0; from < sectionChunks.size(); from += CHUNKS_PER_CALL) {
                    List<ChunkRow> batch = sectionChunks.subList(from, Math.min(sectionChunks.size(), from + CHUNKS_PER_CALL));
                    Tasks.SummaryTask task = new Tasks.SummaryTask(title, mode.name(), batch, perSection, statements.size());
                    Batch result = model.invoke(PromptBuilder.summary(task), raw -> parse(raw, batch));
                    statements.addAll(result.statements());
                    dropped += result.dropped();
                }
                sections.add(new Section(title, range(doc.id(), sectionChunks), statements.isEmpty(), statements));
            }
        }
        sections = applyLimits(sections, mode);

        String title = docs.stream().map(DocumentRow::title).collect(Collectors.joining(", "));
        var now = time.now();
        List<Section> finalSections = sections;
        String markdown = TemplateRenderer.render(template.content(), title, now,
                Map.of("sections", (Function<Footnotes, String>) fn -> renderSections(finalSections, fn)));
        String contentJson = json.writeValueAsString(new Content(sections));
        long id = repo.insert(KIND, mode.name(), template.id(), contentJson, markdown, model.mode().name(),
                model.modelName(), dropped, now, req.documentIds());
        return get(id);
    }

    record Batch(List<Statement> statements, int dropped) {
    }

    /**
     * 모델 출력 → 근거 검증된 문장. 근거가 0개가 된 문장은 버리고 dropped +1 (R12).
     * text 가 1~300자를 벗어난 문장도 버리지만 dropped 에는 넣지 않는다 (R19: droppedCount 는 근거 실패만 센다).
     */
    static Batch parse(String raw, List<ChunkRow> batch) {
        JsonNode root = JsonOutput.parseObject(raw);
        Map<Long, ChunkRow> allowed = batch.stream().collect(Collectors.toMap(ChunkRow::id, Function.identity()));
        List<Statement> out = new ArrayList<>();
        int dropped = 0;
        for (JsonNode item : JsonOutput.requireArray(root, "statements")) {
            String text = JsonOutput.string(item, "text");
            text = text == null ? null : text.strip();
            int len = TextNormalizer.length(text);
            if (text == null || len < 1 || len > 300) {
                continue;
            }
            List<Citation> cites = CitationValidator.validate(JsonOutput.citations(item), allowed);
            if (cites.isEmpty()) {
                dropped++;
                continue;
            }
            out.add(new Statement(text, cites));
        }
        return new Batch(out, dropped);
    }

    /** R19 분량 제한. 잘라낸 문장은 dropped 에 넣지 않는다. */
    static List<Section> applyLimits(List<Section> sections, Mode mode) {
        int perSection = mode == Mode.ONE_PAGE ? ONE_PAGE_PER_SECTION : DETAILED_PER_SECTION;
        int budget = mode == Mode.ONE_PAGE ? ONE_PAGE_TOTAL : Integer.MAX_VALUE;
        List<Section> out = new ArrayList<>();
        for (Section s : sections) {
            if (s.notFoundInSource()) {
                out.add(s); // 근거가 없어 0개 → "자료에 없음"으로 남긴다 (R13)
                continue;
            }
            int keep = Math.min(Math.min(perSection, s.statements().size()), budget);
            if (keep == 0) {
                continue; // 분량 제한으로 0개 → 결과에서 뺀다
            }
            budget -= keep;
            out.add(new Section(s.title(), s.sourceRange(), false, List.copyOf(s.statements().subList(0, keep))));
        }
        return out;
    }

    static SourceRange range(long documentId, List<ChunkRow> sectionChunks) {
        Integer from = null;
        Integer to = null;
        for (ChunkRow c : sectionChunks) {
            if (c.page() != null) {
                from = from == null ? c.page() : Math.min(from, c.page());
                to = to == null ? c.page() : Math.max(to, c.page());
            }
        }
        return new SourceRange(documentId, from, to, sectionChunks.get(0).sectionPath());
    }

    static String renderSections(List<Section> sections, Footnotes fn) {
        StringBuilder sb = new StringBuilder();
        for (Section s : sections) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append("## ").append(MarkdownText.inline(s.title())).append('\n');
            if (s.notFoundInSource()) {
                sb.append(NOT_IN_SOURCE).append('\n');
                continue;
            }
            for (Statement st : s.statements()) {
                sb.append("- ").append(MarkdownText.inline(st.text())).append(fn.refs(st.citations())).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    public Response get(long id) {
        GenerationRepository.Row row = repo.find(KIND, id)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.SUMMARY_NOT_FOUND, "요약본", id));
        return toResponse(row);
    }

    public PageResponse<Response> list(Long documentId, int page, int size) {
        PageResponse.validate(page, size);
        List<Response> items = repo.list(KIND, documentId, page, size).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, page, size, repo.count(KIND, documentId));
    }

    public void delete(long id) {
        if (!repo.delete(KIND, id)) {
            throw ApiException.notFound(ErrorCode.SUMMARY_NOT_FOUND, "요약본", id);
        }
    }

    private Response toResponse(GenerationRepository.Row r) {
        Content content = json.readValue(r.contentJson(), Content.class);
        return new Response(r.id(), r.kind(), r.mode(), r.documentIds(), r.templateId(), r.modelMode(),
                r.droppedCount(), content.sections(), r.markdown(), time.toZone(r.createdAt()));
    }
}
