package app.studybuddy.ai;

import java.util.Optional;

import app.studybuddy.config.StudyBuddyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 모델 모드 결정 (R16): study-buddy.ai.mode=fake 면 FAKE, 아니면 ANTHROPIC_API_KEY 가 있을 때 REAL.
 */
@Configuration
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    @ConditionalOnMissingBean
    public ApiKeySource apiKeySource() {
        return ApiKeySource.fromEnvironment();
    }

    @Bean
    @ConditionalOnMissingBean
    public Sleeper sleeper() {
        return d -> Thread.sleep(d.toMillis());
    }

    @Bean
    @ConditionalOnMissingBean
    public ChatGateway chatGateway(StudyBuddyProperties props, ApiKeySource keys) {
        StudyBuddyProperties.Ai ai = props.ai();
        Optional<String> key = "fake".equalsIgnoreCase(ai.mode()) ? Optional.empty() : keys.apiKey();
        if (key.isEmpty()) {
            log.info("모델 모드: FAKE (가짜 모델)");
            return new FakeChatGateway();
        }
        AnthropicChatOptions options = AnthropicChatOptions.builder()
                .apiKey(key.get())
                .model(ai.model())
                .maxTokens(ai.maxTokens())
                .timeout(ai.timeout())
                .maxRetries(0)
                .build();
        AnthropicChatModel model = AnthropicChatModel.builder().options(options).build();
        log.info("모델 모드: REAL (model={})", ai.model());
        return new ClaudeChatGateway(model, ai.model());
    }
}
