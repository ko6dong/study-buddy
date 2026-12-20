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
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.document.DocumentRepository;
import app.studybuddy.document.DocumentRow;
import app.studybuddy.document.DocumentStatus;

import org.springframework.stereotype.Component;

/** 생성 입력 자료 검사 (R10). */
@Component
public class DocumentInputs {

    private final DocumentRepository documents;
    private final int maxCalls;
    private final int maxChunks;

    public DocumentInputs(DocumentRepository documents, StudyBuddyProperties props) {
        this.documents = documents;
        this.maxCalls = props.ai().maxCallsPerRequest();
        this.maxChunks = props.ai().maxChunksPerRequest();
    }

    /**
     * 비용 상한: 모델을 부르기 전에 이 요청에 필요한 모델 호출 수(재시도 제외)와 넣을 청크 수를 확인한다.
     * 넘으면 422 GENERATION_TOO_LARGE. 한 호출은 형식 오류·일시 오류로 최대 6번까지 다시 불릴 수 있다(ModelInvoker).
     */
    public void checkBudget(int calls, int chunkCount) {
        if (calls > maxCalls || chunkCount > maxChunks) {
            throw new ApiException(ErrorCode.GENERATION_TOO_LARGE,
                    "자료가 너무 많아 한 번에 만들 수 없습니다: 모델 호출 " + calls + "회(최대 " + maxCalls + "회), 청크 "
                            + chunkCount + "개(최대 " + maxChunks + "개)가 필요합니다. 자료 수를 줄이거나 나눠서 요청하세요.",
                    Map.of("requiredCalls", calls, "maxCalls", maxCalls, "chunkCount", chunkCount, "maxChunks", maxChunks));
        }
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
