package app.studybuddy.ai;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelInvokerTest {

    static class Scripted implements ChatGateway {
        final Deque<Supplier<String>> script = new ArrayDeque<>();
        int calls;

        @Override
        public String call(ModelRequest request) {
            calls++;
            return script.removeFirst().get();
        }

        @Override
        public ModelMode mode() {
            return ModelMode.REAL;
        }

        @Override
        public String modelName() {
            return "test-model";
        }
    }

    private final List<Duration> sleeps = new ArrayList<>();
    private final ModelRequest req = new ModelRequest(TaskKind.SUMMARY, "s", "u", null);

    private static String parse(String raw) {
        JsonOutput.requireArray(JsonOutput.parseObject(raw), "statements");
        return raw;
    }

    @Test
    void ac30_invalidTwiceGives502AfterTwoCalls() {
        Scripted g = new Scripted();
        g.script.add(() -> "not json");
        g.script.add(() -> "not json");
        ModelInvoker inv = new ModelInvoker(g, sleeps::add);
        assertThatThrownBy(() -> inv.invoke(req, ModelInvokerTest::parse))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.MODEL_OUTPUT_INVALID);
        assertThat(g.calls).isEqualTo(2);
    }

    @Test
    void ac31_invalidThenValidSucceeds() {
        Scripted g = new Scripted();
        g.script.add(() -> "{\"statements\": 3}");
        g.script.add(() -> "```json\n{\"statements\": []}\n```");
        assertThat(new ModelInvoker(g, sleeps::add).invoke(req, ModelInvokerTest::parse)).contains("statements");
        assertThat(g.calls).isEqualTo(2);
    }

    @Test
    void ac32_transientThreeTimesGives503WithBackoff() {
        Scripted g = new Scripted();
        for (int i = 0; i < 3; i++) {
            g.script.add(() -> {
                throw new TransientModelException("HTTP 529", null);
            });
        }
        assertThatThrownBy(() -> new ModelInvoker(g, sleeps::add).invoke(req, ModelInvokerTest::parse))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.MODEL_UNAVAILABLE);
        assertThat(g.calls).isEqualTo(3);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    @Test
    void r15_nonTransientFailureIsNotRetried() {
        Scripted g = new Scripted();
        g.script.add(() -> {
            throw new ModelCallException("HTTP 401", null);
        });
        assertThatThrownBy(() -> new ModelInvoker(g, sleeps::add).invoke(req, ModelInvokerTest::parse))
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.MODEL_UNAVAILABLE);
        assertThat(g.calls).isEqualTo(1);
    }

    @Test
    void r15_classifiesAnthropicErrors() {
        assertThat(ClaudeChatGateway.classify(new RuntimeException(new java.net.SocketTimeoutException("t"))))
                .isInstanceOf(TransientModelException.class);
        assertThat(ClaudeChatGateway.classify(new IllegalStateException("boom"))).isInstanceOf(ModelCallException.class);
    }
}
