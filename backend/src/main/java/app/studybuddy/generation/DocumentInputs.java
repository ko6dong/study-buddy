package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.FieldErrors;
import app.studybuddy.document.DocumentRepository;
import app.studybuddy.document.DocumentRow;
import app.studybuddy.document.DocumentStatus;

import org.springframework.stereotype.Component;

/** 생성 입력 자료 검사 (R10). */
@Component
public class DocumentInputs {

    private final DocumentRepository documents;

    public DocumentInputs(DocumentRepository documents) {
        this.documents = documents;
    }

    /** 요청 순서대로 READY 자료를 돌려준다. */
    public List<DocumentRow> requireReady(List<Long> ids) {
        checkShape(ids);
        Map<Long, DocumentRow> found = documents.findByIds(ids).stream()
                .collect(Collectors.toMap(DocumentRow::id, Function.identity()));
        List<Long> missing = ids.stream().filter(id -> !found.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.DOCUMENT_NOT_FOUND, "자료를 찾을 수 없습니다: " + missing,
                    Map.of("documentIds", missing));
        }
        List<Long> notReady = ids.stream().filter(id -> found.get(id).status() != DocumentStatus.READY).toList();
        if (!notReady.isEmpty()) {
            throw new ApiException(ErrorCode.DOCUMENT_NOT_READY, "처리가 끝나지 않았거나 실패한 자료가 있습니다: " + notReady,
                    Map.of("documentIds", notReady));
        }
        List<DocumentRow> out = new ArrayList<>();
        for (Long id : ids) {
            out.add(found.get(id));
        }
        return out;
    }

    public static void checkShape(List<Long> ids) {
        FieldErrors errors = new FieldErrors();
        if (ids == null || ids.isEmpty() || ids.size() > 10) {
            errors.add("documentIds", "1~10개여야 합니다.");
        } else if (ids.stream().anyMatch(java.util.Objects::isNull)) {
            errors.add("documentIds", "null 을 넣을 수 없습니다.");
        } else if (new HashSet<>(ids).size() != ids.size()) {
            errors.add("documentIds", "중복 없이 넣어야 합니다.");
        }
        errors.throwIfAny();
    }
}
