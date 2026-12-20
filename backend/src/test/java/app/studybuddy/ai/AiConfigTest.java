package app.studybuddy.ai;

import java.util.Optional;

import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.embedding.HashEmbeddingService;
import app.studybuddy.system.SystemController;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AiConfigTest {

    private static final String KEY = "test-key-not-real";

    private static StudyBuddyProperties props(String mode) {
        return new StudyBuddyProperties("Asia/Seoul", new StudyBuddyProperties.Upload(20_971_520), null, null,
                new StudyBuddyProperties.Ai(mode, "claude-sonnet-5-5", java.time.Duration.ofSeconds(60), 8192, 20, 800),
                null, null, null, null);
    }

    private static String statusJson(ChatGateway g) {
        SystemController c = new SystemController(new ModelInvoker(g, d -> {
        }), new HashEmbeddingService(), props("auto"));
        return JsonMapper.builder().build().writeValueAsString(c.status());
    }

    @Test
    void ac33_noKeyOrBlankKeyIsFake() {
        ChatGateway none = new AiConfig().chatGateway(props("auto"), () -> ApiKeySource.normalize(null));
        assertThat(none.mode()).isEqualTo(ModelMode.FAKE);
        assertThat(statusJson(none)).contains("\"modelMode\":\"FAKE\"").contains("\"chatModel\":null");
        ChatGateway blank = new AiConfig().chatGateway(props("auto"), () -> ApiKeySource.normalize("   "));
        assertThat(blank.mode()).isEqualTo(ModelMode.FAKE);
    }

    @Test
    void ac33_keyGivesRealAndNeverLeaksKey() {
        ChatGateway real = new AiConfig().chatGateway(props("auto"), () -> Optional.of(KEY));
        assertThat(real.mode()).isEqualTo(ModelMode.REAL);
        String json = statusJson(real);
        assertThat(json).contains("\"modelMode\":\"REAL\"").contains("\"chatModel\":\"claude-sonnet-5-5\"");
        assertThat(json).doesNotContain(KEY).doesNotContain("sk-ant");
    }

    @Test
    void r16_fakeModeForcedEvenWithKey() {
        assertThat(new AiConfig().chatGateway(props("fake"), () -> Optional.of(KEY)).mode()).isEqualTo(ModelMode.FAKE);
    }
}
