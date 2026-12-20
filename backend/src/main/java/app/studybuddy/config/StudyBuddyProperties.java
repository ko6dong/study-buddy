package app.studybuddy.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code study-buddy.*} 설정. API 키는 여기에 두지 않는다(환경변수에서만 읽음, R16). */
@ConfigurationProperties("study-buddy")
public record StudyBuddyProperties(
        @DefaultValue("Asia/Seoul") String zone,
        @DefaultValue Upload upload,
        @DefaultValue Chunk chunk,
        @DefaultValue Search search,
        @DefaultValue Ai ai,
        @DefaultValue Embedding embedding,
        @DefaultValue Mcp mcp,
        @DefaultValue Ingest ingest,
        @DefaultValue Web web) {

    public record Upload(@DefaultValue("20971520") long maxBytes) {
    }

    public record Chunk(@DefaultValue("500") int maxChars, @DefaultValue("50") int overlapChars) {
    }

    public record Search(@DefaultValue("0.85") double minScore) {
    }

    /**
     * maxCallsPerRequest·maxChunksPerRequest: 요약본·족보 한 요청이 쓸 수 있는 모델 호출 수(재시도 제외)와
     * 모델에 넣을 청크 수의 상한. 넘으면 모델을 부르기 전에 422 GENERATION_TOO_LARGE 로 거절한다(비용 상한).
     */
    public record Ai(@DefaultValue("auto") String mode,
                     @DefaultValue("claude-sonnet-5-5") String model,
                     @DefaultValue("60s") Duration timeout,
                     @DefaultValue("8192") int maxTokens,
                     @DefaultValue("20") int maxCallsPerRequest,
                     @DefaultValue("800") int maxChunksPerRequest) {
    }

    public record Embedding(@DefaultValue("onnx") String provider,
                            Path modelDir,
                            @DefaultValue("true") boolean allowDownload) {
    }

    /**
     * MCP add_document 가 읽을 수 있는 폴더. 비어 있으면 add_document 는 파일을 읽지 않는다
     * (STUDY_BUDDY_MCP_ROOT 필수). 드라이브 루트·사용자 홈 폴더도 거부한다.
     */
    public record Mcp(String allowedRoot) {
    }

    /**
     * 끊긴 처리 정리 (StaleDocumentSweeper). heartbeat 마다 맡은 자료의 생존 신호를 갱신하고 정리를 돌린다.
     * stale-after 는 heartbeat 의 몇 배로 둔다.
     * <p>
     * 처리 한도: 대기열 크기, PDF 페이지 수, 추출 글자 수, 청크 수, PDFBox 메모리, 처리 시간.
     * 한도를 넘으면 FAILED (DOCUMENT_TOO_LARGE / PROCESSING_TIMEOUT), 대기열이 차면 업로드가 503.
     */
    public record Ingest(@DefaultValue("3m") Duration staleAfter, @DefaultValue("1m") Duration heartbeat,
                         @DefaultValue("16") int queueCapacity,
                         @DefaultValue("2000") int maxPages,
                         @DefaultValue("5000000") long maxChars,
                         @DefaultValue("20000") int maxChunks,
                         @DefaultValue("268435456") long pdfMemoryBytes,
                         @DefaultValue("10m") Duration timeout) {
    }

    /**
     * 웹 요청 검사 (LocalRequestGuard). Host 는 이 서버 주소(127.0.0.1·localhost·[::1] + 포트)와
     * extraOrigins 의 host:port 만 받고, 쓰기 요청의 Origin 은 이 서버의 출처와 extraOrigins 만 받는다.
     * 기본 extraOrigins 는 Vite 개발 서버(/api 프록시).
     */
    public record Web(@DefaultValue({"http://127.0.0.1:5173", "http://localhost:5173"}) List<String> extraOrigins) {
    }
}
