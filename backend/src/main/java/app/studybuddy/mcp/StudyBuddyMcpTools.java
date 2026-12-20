package app.studybuddy.mcp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.FieldErrors;
import app.studybuddy.common.LogSafe;
import app.studybuddy.common.ProblemBody;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.document.DocumentResponse;
import app.studybuddy.document.DocumentService;
import app.studybuddy.generation.CheatsheetModels;
import app.studybuddy.generation.CheatsheetService;
import app.studybuddy.generation.SummaryModels;
import app.studybuddy.generation.SummaryService;
import app.studybuddy.quiz.AttemptService;
import app.studybuddy.quiz.Difficulty;
import app.studybuddy.quiz.QuestionType;
import app.studybuddy.quiz.QuizModels;
import app.studybuddy.quiz.QuizService;
import app.studybuddy.review.ReviewService;
import app.studybuddy.search.SearchService;
import app.studybuddy.template.TemplateService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * MCP 도구 (명세 3.12). REST 와 같은 서비스 계층을 부른다. 결과는 REST 응답과 같은 JSON 텍스트,
 * 오류는 isError=true 와 3.11 의 code/detail.
 */
@Component
@Profile("mcp")
public class StudyBuddyMcpTools {

    private static final Logger log = LoggerFactory.getLogger(StudyBuddyMcpTools.class);
    static final long WAIT_MILLIS = 300_000;

    private final DocumentService documents;
    private final SearchService search;
    private final TemplateService templates;
    private final SummaryService summaries;
    private final CheatsheetService cheatsheets;
    private final QuizService quizzes;
    private final AttemptService attempts;
    private final ReviewService reviews;
    private final ObjectMapper json;
    /** 허용 폴더가 없거나 쓸 수 없으면 null 이고, 그 이유는 guardProblem. */
    private final PathGuard guard;
    private final String guardProblem;

    public StudyBuddyMcpTools(DocumentService documents, SearchService search, TemplateService templates,
                              SummaryService summaries, CheatsheetService cheatsheets, QuizService quizzes,
                              AttemptService attempts, ReviewService reviews, ObjectMapper json,
                              StudyBuddyProperties props) {
        this.documents = documents;
        this.search = search;
        this.templates = templates;
        this.summaries = summaries;
        this.cheatsheets = cheatsheets;
        this.quizzes = quizzes;
        this.attempts = attempts;
        this.reviews = reviews;
        this.json = json;
        PathGuard g = null;
        String problem = null;
        try {
            g = PathGuard.of(props.mcp() == null ? null : props.mcp().allowedRoot());
        } catch (IllegalStateException e) {
            problem = e.getMessage();
            log.warn("add_document 를 쓸 수 없습니다: {}", problem);
        }
        this.guard = g;
        this.guardProblem = problem;
    }

    @McpTool(name = "add_document",
            description = "공부 자료 파일(PDF, .md/.markdown, UTF-8 .txt)을 등록한다. path 는 허용 폴더(STUDY_BUDDY_MCP_ROOT, 필수) 아래의 절대 경로. "
                    + "처리(텍스트 추출·청크·임베딩)가 끝날 때까지 최대 300초 기다려 READY/FAILED 상태를 돌려준다. "
                    + "같은 내용의 자료가 이미 있으면 isError 와 code=DUPLICATE_DOCUMENT, details.existingDocumentId 를 돌려준다.",
            annotations = @McpTool.McpAnnotations(title = "자료 등록", readOnlyHint = false, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public CallToolResult addDocument(
            @McpToolParam(description = "자료 파일의 절대 경로", required = true) String path,
            @McpToolParam(description = "자료 제목(1~200자). 없으면 확장자를 뗀 파일명", required = false) String title) {
        return run("add_document", () -> {
            if (guard == null) {
                throw PathGuard.reject(guardProblem);
            }
            Path file = guard.resolve(path);
            byte[] bytes = guard.read(file, documents.maxBytes(), documents::checkSize);
            DocumentResponse doc = documents.upload(file.getFileName().toString(), title, bytes);
            return waitForProcessing(doc.id());
        });
    }

    private DocumentResponse waitForProcessing(long id) {
        long deadline = System.currentTimeMillis() + WAIT_MILLIS;
        DocumentResponse doc = documents.get(id);
        while (("UPLOADED".equals(doc.status()) || "PROCESSING".equals(doc.status()))
                && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            doc = documents.get(id);
        }
        return doc;
    }

    @McpTool(name = "list_documents", description = "등록된 자료 목록(최신순, 최대 100개). status 로 거를 수 있다.",
            annotations = @McpTool.McpAnnotations(title = "자료 목록", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult listDocuments(
            @McpToolParam(description = "UPLOADED, PROCESSING, READY, FAILED 중 하나", required = false) String status) {
        return run("list_documents", () -> documents.list(blankToNull(status), 0, 100));
    }

    @McpTool(name = "search_chunks", description = "질의문과 의미가 가까운 자료 청크를 찾는다 (코사인 유사도가 설정된 최소 점수 이상, 기본 0.85, READY 자료만).",
            annotations = @McpTool.McpAnnotations(title = "자료 검색", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult searchChunks(
            @McpToolParam(description = "질의문(1~500자)", required = true) String query,
            @McpToolParam(description = "검색할 자료 ID 목록. 없으면 READY 자료 전체", required = false) List<Long> documentIds,
            @McpToolParam(description = "결과 수 1~20, 기본 8", required = false) Integer topK) {
        return run("search_chunks", () -> search.search(query, documentIds, topK));
    }

    @McpTool(name = "list_templates", description = "등록된 요약·족보 양식 목록.",
            annotations = @McpTool.McpAnnotations(title = "양식 목록", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult listTemplates(
            @McpToolParam(description = "SUMMARY 또는 CHEATSHEET", required = false) String kind) {
        return run("list_templates", () -> templates.list(blankToNull(kind), 0, 100));
    }

    @McpTool(name = "create_summary",
            description = "자료로 근거(각주)가 달린 요약본을 만든다. 결과의 markdown 을 그대로 보여 주면 된다.",
            annotations = @McpTool.McpAnnotations(title = "요약본 만들기", readOnlyHint = false, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public CallToolResult createSummary(
            @McpToolParam(description = "자료 ID 목록(1~10개, READY)", required = true) List<Long> documentIds,
            @McpToolParam(description = "ONE_PAGE(한 장 요약) 또는 DETAILED(상세 요약)", required = true) String mode,
            @McpToolParam(description = "SUMMARY 양식 ID. 없으면 기본 양식", required = false) Long templateId) {
        return run("create_summary", () -> summaries.create(new SummaryModels.CreateRequest(documentIds,
                parseEnum(SummaryModels.Mode.class, "mode", mode), templateId)));
    }

    @McpTool(name = "create_cheatsheet",
            description = "자료로 족보(정의, 공식, 개념 비교표, 자주 틀리는 포인트, 예상 질문)를 만든다. 결과의 markdown 을 보여 주면 된다.",
            annotations = @McpTool.McpAnnotations(title = "족보 만들기", readOnlyHint = false, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public CallToolResult createCheatsheet(
            @McpToolParam(description = "자료 ID 목록(1~10개, READY)", required = true) List<Long> documentIds,
            @McpToolParam(description = "CHEATSHEET 양식 ID. 없으면 기본 양식", required = false) Long templateId) {
        return run("create_cheatsheet", () -> cheatsheets.create(new CheatsheetModels.CreateRequest(documentIds, templateId)));
    }

    @McpTool(name = "create_quiz",
            description = "자료로 연습문제를 만들고 정답이 근거와 맞는지 자동 검증한다. 결과에는 정답이 없다. "
                    + "문제를 한 번에 하나씩 내고 submit_answer 로 채점한다.",
            annotations = @McpTool.McpAnnotations(title = "연습문제 만들기", readOnlyHint = false, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public CallToolResult createQuiz(
            @McpToolParam(description = "자료 ID 목록(1~10개, READY)", required = true) List<Long> documentIds,
            @McpToolParam(description = "문제 유형 1~3개: MULTIPLE_CHOICE, SHORT_ANSWER, ESSAY", required = true) List<String> types,
            @McpToolParam(description = "EASY, NORMAL, HARD", required = true) String difficulty,
            @McpToolParam(description = "문제 수 1~20", required = true) Integer count,
            @McpToolParam(description = "주제(선택). 있으면 그 주제와 관련된 부분에서만 낸다", required = false) String topic) {
        return run("create_quiz", () -> {
            List<QuestionType> parsedTypes = types == null ? null
                    : types.stream().map(t -> parseEnum(QuestionType.class, "types", t)).toList();
            return quizzes.create(new QuizModels.CreateRequest(documentIds, parsedTypes,
                    parseEnum(Difficulty.class, "difficulty", difficulty), count, blankToNull(topic)));
        });
    }

    @McpTool(name = "submit_answer",
            description = "문제 하나의 답안을 채점하고 정답·해설·근거와 복습 상태를 돌려준다. "
                    + "객관식은 answer={\"selectedIndex\":0~3}, 단답·서술형은 answer={\"text\":\"...\"}.",
            annotations = @McpTool.McpAnnotations(title = "답안 제출", readOnlyHint = false, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public CallToolResult submitAnswer(
            @McpToolParam(description = "문제 ID", required = true) Long questionId,
            @McpToolParam(description = "답안 객체: {\"selectedIndex\": 정수} 또는 {\"text\": \"문자열\"}", required = true)
            Map<String, Object> answer) {
        return run("submit_answer", () -> {
            if (questionId == null) {
                throw FieldErrors.single("questionId", "필수입니다.");
            }
            ObjectNode body = json.createObjectNode();
            body.set("answer", answer == null ? null : json.valueToTree(answer));
            return attempts.submit(questionId, body);
        });
    }

    @McpTool(name = "list_due_reviews", description = "오늘 복습할 문제(오답 노트에서 기한이 된 것). 정답은 없다.",
            annotations = @McpTool.McpAnnotations(title = "오늘의 복습", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult listDueReviews(
            @McpToolParam(description = "최대 개수 1~100, 기본 20", required = false) Integer limit) {
        return run("list_due_reviews", () -> reviews.due(limit));
    }

    // ---- 공통 ----

    private CallToolResult run(String tool, Supplier<Object> body) {
        try {
            Object result = body.get();
            return CallToolResult.builder().addTextContent(json.writeValueAsString(result)).isError(false).build();
        } catch (ApiException e) {
            log.info("{} 실패: {}", tool, e.code());
            return error(tool, e.code(), e.getMessage(), e.details());
        } catch (RuntimeException e) {
            log.error("{} 처리 중 예기치 못한 오류: {}", tool, LogSafe.describe(e));
            log.debug("{} 오류 상세", tool, e);
            return error(tool, ErrorCode.INTERNAL_ERROR, "서버 내부 오류가 발생했습니다.", Map.of());
        }
    }

    private CallToolResult error(String tool, ErrorCode code, String detail, Map<String, ?> details) {
        Map<String, Object> body = ProblemBody.of(code, detail, "mcp:" + tool, details);
        return CallToolResult.builder().addTextContent(json.writeValueAsString(body)).isError(true).build();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    static <E extends Enum<E>> E parseEnum(Class<E> type, String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.strip());
        } catch (IllegalArgumentException e) {
            throw FieldErrors.single(field, "허용되지 않는 값입니다: " + value);
        }
    }
}
