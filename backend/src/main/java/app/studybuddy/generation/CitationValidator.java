package app.studybuddy.generation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.studybuddy.ai.JsonOutput.CitationInput;
import app.studybuddy.common.TextNormalizer;
import app.studybuddy.document.ChunkRow;

/**
 * 근거 검증 (R12).
 * <ul>
 *   <li>chunkId 는 그 호출에 넣은 청크 중 하나</li>
 *   <li>정규화한 quote 가 정규화한 청크 원문의 부분 문자열, 길이 5~200자</li>
 *   <li>documentId, documentTitle, page, headingPath 는 DB 값으로 채운다 (모델 값 무시)</li>
 * </ul>
 */
public final class CitationValidator {

    public static final int MIN_QUOTE = 5;
    public static final int MAX_QUOTE = 200;

    private CitationValidator() {
    }

    public static List<Citation> validate(List<CitationInput> inputs, Map<Long, ChunkRow> allowed) {
        List<Citation> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (CitationInput in : inputs) {
            validateOne(in, allowed).ifPresent(c -> {
                if (seen.add(c.chunkId() + "\u0000" + c.quote())) {
                    out.add(c);
                }
            });
        }
        return out;
    }

    public static java.util.Optional<Citation> validateOne(CitationInput in, Map<Long, ChunkRow> allowed) {
        if (in == null || in.chunkId() == null || in.quote() == null) {
            return java.util.Optional.empty();
        }
        ChunkRow chunk = allowed.get(in.chunkId());
        if (chunk == null) {
            return java.util.Optional.empty();
        }
        String quote = TextNormalizer.citation(in.quote());
        int len = TextNormalizer.length(quote);
        if (len < MIN_QUOTE || len > MAX_QUOTE) {
            return java.util.Optional.empty();
        }
        if (!TextNormalizer.citation(chunk.content()).contains(quote)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Citation(chunk.id(), chunk.documentId(), chunk.documentTitle(), chunk.page(),
                chunk.headingPath(), quote));
    }
}
