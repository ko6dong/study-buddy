package app.studybuddy.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import app.studybuddy.ai.ChatGateway;
import app.studybuddy.ai.FakeChatGateway;
import app.studybuddy.ai.ModelMode;
import app.studybuddy.ai.ModelRequest;
import app.studybuddy.ai.TaskKind;

/**
 * 테스트용 모델 (목). 기본은 FakeChatGateway 에 맡기고, 작업 종류별로 응답을 바꿔 끼울 수 있다.
 * 받은 요청을 모두 기록한다(호출 수, 프롬프트 검사).
 */
public class ScriptedChatGateway implements ChatGateway {

    private final FakeChatGateway fake = new FakeChatGateway();
    private final List<ModelRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile Function<ModelRequest, String> handler;
    private volatile ModelMode mode = ModelMode.FAKE;

    public void reset() {
        requests.clear();
        handler = null;
        mode = ModelMode.FAKE;
    }

    /** null 을 돌려주면 가짜 모델 응답을 쓴다. 예외를 던지면 그대로 전달된다. */
    public void handle(Function<ModelRequest, String> h) {
        this.handler = h;
    }

    public void mode(ModelMode m) {
        this.mode = m;
    }

    public List<ModelRequest> requests() {
        return List.copyOf(requests);
    }

    public long count(TaskKind kind) {
        return requests().stream().filter(r -> r.kind() == kind).count();
    }

    @Override
    public String call(ModelRequest request) {
        requests.add(request);
        Function<ModelRequest, String> h = handler;
        if (h != null) {
            String out = h.apply(request);
            if (out != null) {
                return out;
            }
        }
        return fake.call(request);
    }

    @Override
    public ModelMode mode() {
        return mode;
    }

    @Override
    public String modelName() {
        return mode == ModelMode.REAL ? "test-model" : null;
    }
}
