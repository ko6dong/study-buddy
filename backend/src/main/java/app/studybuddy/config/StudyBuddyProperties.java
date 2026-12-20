package app.studybuddy.config;

import java.nio.file.Path;
import java.time.Duration;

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
        @DefaultValue Ingest ingest) {

    public record Upload(@DefaultValue("20971520") long maxBytes) {
    }

    public record Chunk(@DefaultValue("500") int maxChars, @DefaultValue("50") int overlapChars) {
    }

    public record Search(@DefaultValue("0.80") double minScore) {
    }

    public record Ai(@DefaultValue("auto") String mode,
                     @DefaultValue("claude-sonnet-5-5") String model,
                     @DefaultValue("60s") Duration timeout,
                     @DefaultValue("8192") int maxTokens) {
    }

    public record Embedding(@DefaultValue("onnx") String provider,
                            Path modelDir,
                            @DefaultValue("true") boolean allowDownload) {
    }

    public record Mcp(Path allowedRoot) {
    }

    public record Ingest(@DefaultValue("10m") Duration staleAfter) {
    }
}
