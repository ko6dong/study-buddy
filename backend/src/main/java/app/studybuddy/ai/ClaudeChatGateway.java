package app.studybuddy.ai;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.concurrent.TimeoutException;

import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

/** 실제 Claude 호출 (Spring AI Anthropic). 재시도는 ModelInvoker 가 한다(SDK 재시도는 0). */
public class ClaudeChatGateway implements ChatGateway {

    private final ChatModel chatModel;
    private final String modelName;

    public ClaudeChatGateway(ChatModel chatModel, String modelName) {
        this.chatModel = chatModel;
        this.modelName = modelName;
    }

    @Override
    public String call(ModelRequest request) {
        try {
            ChatResponse res = chatModel.call(new Prompt(List.of(
                    new SystemMessage(request.system()), new UserMessage(request.user()))));
            if (res == null || res.getResult() == null || res.getResult().getOutput() == null) {
                return "";
            }
            String text = res.getResult().getOutput().getText();
            return text == null ? "" : text;
        } catch (RuntimeException e) {
            throw classify(e);
        }
    }

    static RuntimeException classify(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof AnthropicServiceException s) {
                int code = s.statusCode();
                if (code == 408 || code == 429 || code >= 500) {
                    return new TransientModelException("HTTP " + code, null);
                }
                return new ModelCallException("HTTP " + code, null);
            }
            if (t instanceof AnthropicIoException || t instanceof SocketTimeoutException
                    || t instanceof HttpTimeoutException || t instanceof TimeoutException
                    || t instanceof InterruptedIOException) {
                return new TransientModelException("I/O or timeout: " + t.getClass().getSimpleName(), null);
            }
        }
        // 키 등 민감 정보가 메시지에 섞일 수 있어 원인 예외는 붙이지 않고 종류만 남긴다.
        return new ModelCallException(e.getClass().getSimpleName(), null);
    }

    @Override
    public ModelMode mode() {
        return ModelMode.REAL;
    }

    @Override
    public String modelName() {
        return modelName;
    }
}
