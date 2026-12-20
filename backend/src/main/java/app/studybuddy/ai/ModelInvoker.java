package app.studybuddy.ai;

import java.time.Duration;
import java.util.function.Function;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 모델 호출 + 재시도 규칙.
 * <ul>
 *   <li>R15: 시간 초과·429·5xx 는 최대 2회 재시도(대기 1초, 2초). 그래도 실패하면 503 MODEL_UNAVAILABLE.</li>
 *   <li>R14: JSON 파싱·스키마 실패면 같은 호출을 1회 다시 한다. 다시 실패하면 502 MODEL_OUTPUT_INVALID.</li>
 * </ul>
 * REAL 에서 실패해도 FAKE 로 바꾸지 않는다 (R16).
 */
@Component
public class ModelInvoker {

    private static final Logger log = LoggerFactory.getLogger(ModelInvoker.class);
    private static final int MAX_TRANSIENT_RETRIES = 2;

    private final ChatGateway gateway;
    private final Sleeper sleeper;

    public ModelInvoker(ChatGateway gateway, Sleeper sleeper) {
        this.gateway = gateway;
        this.sleeper = sleeper;
    }

    public ModelMode mode() {
        return gateway.mode();
    }

    public String modelName() {
        return gateway.modelName();
    }

    public <T> T invoke(ModelRequest request, Function<String, T> parser) {
        for (int attempt = 1; ; attempt++) {
            String raw = callWithRetry(request);
            try {
                return parser.apply(raw);
            } catch (ModelOutputException | tools.jackson.core.JacksonException e) {
                // 출력 원문에는 자료 내용이 들어 있을 수 있어 길이만 남긴다 (R44).
                log.warn("모델 출력 형식 오류 ({}, 시도 {}): {} (length={})", request.kind(), attempt,
                        e.getClass().getSimpleName(), raw == null ? 0 : raw.length());
                if (attempt >= 2) {
                    throw new ApiException(ErrorCode.MODEL_OUTPUT_INVALID,
                            "모델 출력 형식이 올바르지 않습니다. 잠시 후 다시 시도하세요.");
                }
            }
        }
    }

    private String callWithRetry(ModelRequest request) {
        for (int retry = 0; ; retry++) {
            try {
                return gateway.call(request);
            } catch (TransientModelException e) {
                log.warn("모델 호출 일시 실패 ({}, 재시도 {}): {}", request.kind(), retry, e.getMessage());
                if (retry >= MAX_TRANSIENT_RETRIES) {
                    throw unavailable();
                }
                try {
                    sleeper.sleep(Duration.ofSeconds(retry + 1L));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw unavailable();
                }
            } catch (ModelCallException e) {
                log.warn("모델 호출 실패 ({}): {}", request.kind(), e.getMessage());
                throw unavailable();
            }
        }
    }

    private static ApiException unavailable() {
        return new ApiException(ErrorCode.MODEL_UNAVAILABLE, "모델을 호출할 수 없습니다. 잠시 후 다시 시도하세요.");
    }
}
