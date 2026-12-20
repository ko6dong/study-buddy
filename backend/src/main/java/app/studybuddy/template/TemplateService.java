package app.studybuddy.template;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.FieldErrors;
import app.studybuddy.common.PageResponse;
import app.studybuddy.common.TimeSource;

import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** 양식 등록·조회·삭제와 생성 시 양식 선택 (R21, R22). */
@Service
public class TemplateService {

    public static final int MAX_CONTENT_BYTES = 20_480;

    /** 생성에 쓸 양식 (기본 양식이면 id null). */
    public record Resolved(Long id, String content) {
    }

    private final TemplateRepository repo;
    private final TimeSource time;
    private final String defaultSummary;
    private final String defaultCheatsheet;

    public TemplateService(TemplateRepository repo, TimeSource time) {
        this.repo = repo;
        this.time = time;
        this.defaultSummary = resource("templates-default/summary.md");
        this.defaultCheatsheet = resource("templates-default/cheatsheet.md");
    }

    public TemplateResponse create(TemplateRequest req) {
        FieldErrors errors = new FieldErrors();
        errors.check(req != null && req.kind() != null, "kind", "SUMMARY 또는 CHEATSHEET 이어야 합니다.");
        String name = req == null || req.name() == null ? null : req.name().strip();
        errors.check(name != null && !name.isEmpty() && name.codePointCount(0, name.length()) <= 100,
                "name", "1~100자여야 합니다.");
        String content = req == null ? null : req.content();
        int bytes = content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
        errors.check(content != null && bytes >= 1 && bytes <= MAX_CONTENT_BYTES,
                "content", "UTF-8 1~" + MAX_CONTENT_BYTES + "바이트여야 합니다.");
        errors.throwIfAny();
        Placeholders.validate(req.kind(), content);
        try {
            long id = repo.insert(req.kind(), name, content, time.now());
            return get(id);
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.DUPLICATE_TEMPLATE_NAME, "같은 종류에 같은 이름의 양식이 이미 있습니다.",
                    Map.of("kind", req.kind().name(), "name", name));
        }
    }

    public TemplateResponse get(long id) {
        return repo.find(id).map(this::toResponse)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.TEMPLATE_NOT_FOUND, "양식", id));
    }

    public PageResponse<TemplateResponse> list(String kind, int page, int size) {
        PageResponse.validate(page, size);
        TemplateKind k = parseKind(kind);
        List<TemplateResponse> items = repo.list(k, page, size).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, page, size, repo.count(k));
    }

    public void delete(long id) {
        if (!repo.delete(id)) {
            throw ApiException.notFound(ErrorCode.TEMPLATE_NOT_FOUND, "양식", id);
        }
    }

    /** templateId 가 null 이면 기본 양식 (R22). 다른 kind 면 TEMPLATE_KIND_MISMATCH. */
    public Resolved resolve(TemplateKind kind, Long templateId) {
        if (templateId == null) {
            return new Resolved(null, kind == TemplateKind.SUMMARY ? defaultSummary : defaultCheatsheet);
        }
        TemplateRepository.Row row = repo.find(templateId)
                .orElseThrow(() -> ApiException.notFound(ErrorCode.TEMPLATE_NOT_FOUND, "양식", templateId));
        if (row.kind() != kind) {
            throw new ApiException(ErrorCode.TEMPLATE_KIND_MISMATCH,
                    "양식 종류가 맞지 않습니다. " + kind.name() + " 양식이 필요합니다.",
                    Map.of("expectedKind", kind.name(), "actualKind", row.kind().name(), "templateId", templateId));
        }
        return new Resolved(row.id(), row.content());
    }

    public static TemplateKind parseKind(String kind) {
        if (kind == null || kind.isBlank()) {
            return null;
        }
        try {
            return TemplateKind.valueOf(kind);
        } catch (IllegalArgumentException e) {
            throw FieldErrors.single("kind", "SUMMARY 또는 CHEATSHEET 이어야 합니다.");
        }
    }

    private TemplateResponse toResponse(TemplateRepository.Row r) {
        return new TemplateResponse(r.id(), r.kind().name(), r.name(), r.content(), time.toZone(r.createdAt()));
    }

    private static String resource(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("기본 양식을 읽지 못했습니다: " + path, e);
        }
    }
}
