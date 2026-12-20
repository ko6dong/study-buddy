package app.studybuddy.search;

import java.util.List;

import app.studybuddy.common.FieldErrors;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.document.ChunkRepository;
import app.studybuddy.embedding.EmbeddingService;

import org.springframework.stereotype.Service;

/** 청크 검색 (R9). */
@Service
public class SearchService {

    public record SearchItem(long chunkId, long documentId, String documentTitle, Integer page, String headingPath,
                             double score, String content) {
    }

    public record SearchResponse(List<SearchItem> items) {
    }

    private final ChunkRepository chunks;
    private final EmbeddingService embeddings;
    private final double minScore;

    public SearchService(ChunkRepository chunks, EmbeddingService embeddings, StudyBuddyProperties props) {
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.minScore = props.search().minScore();
    }

    public SearchResponse search(String q, List<Long> documentIds, Integer topK) {
        int k = topK == null ? 8 : topK;
        new FieldErrors()
                .check(q != null && !q.isBlank(), "q", "공백 제외 1자 이상이어야 합니다.")
                .check(q == null || q.codePointCount(0, q.length()) <= 500, "q", "500자 이하여야 합니다.")
                .check(k >= 1 && k <= 20, "topK", "1~20 사이여야 합니다.")
                .throwIfAny();
        return new SearchResponse(raw(q, documentIds, k).stream()
                .map(s -> new SearchItem(s.chunk().id(), s.chunk().documentId(), s.chunk().documentTitle(),
                        s.chunk().page(), s.chunk().headingPath(), round(s.score()), s.chunk().content()))
                .toList());
    }

    /** 생성 기능(R24)에서 쓰는 검색. */
    public List<ChunkRepository.Scored> raw(String q, List<Long> documentIds, int topK) {
        float[] vec = embeddings.embedQuery(q.strip());
        return chunks.search(vec, documentIds, topK, minScore);
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
