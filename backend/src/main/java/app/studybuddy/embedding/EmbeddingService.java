package app.studybuddy.embedding;

import java.util.List;

/** 로컬 임베딩 (R7). 자료 텍스트와 질의는 외부로 나가지 않는다. */
public interface EmbeddingService {

    /** 저장용: 내부에서 "passage: " 접두어를 붙인다. 결과는 L2 정규화. */
    List<float[]> embedPassages(List<String> texts);

    /** 검색용: 내부에서 "query: " 접두어를 붙인다. 결과는 L2 정규화. */
    float[] embedQuery(String text);

    /** 청크 저장 시 입력("passage: " + text)의 토큰 수 (특수 토큰 포함). */
    int countPassageTokens(String text);

    int dimensions();

    String modelName();

    /** 모델 파일을 미리 읽는다(처음이면 내려받기). 자료 처리 시간 한도에서 이 시간은 뺀다. */
    default void warmUp() {
    }

    /** 모델이 쓸 수 있는 최대 토큰 수 */
    default int maxTokens() {
        return 512;
    }
}
