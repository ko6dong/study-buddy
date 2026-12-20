package app.studybuddy.common;

import java.util.LinkedHashMap;
import java.util.Map;

/** RFC 9457 Problem Details + code/details 확장 (명세 3.1). REST 와 MCP 가 같은 모양을 쓴다. */
public final class ProblemBody {

    private ProblemBody() {
    }

    public static Map<String, Object> of(ErrorCode code, String detail, String instance, Map<String, ?> details) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", code.status().getReasonPhrase());
        body.put("status", code.status().value());
        body.put("detail", detail);
        if (instance != null) {
            body.put("instance", instance);
        }
        body.put("code", code.name());
        body.put("details", details == null ? Map.of() : details);
        return body;
    }
}
