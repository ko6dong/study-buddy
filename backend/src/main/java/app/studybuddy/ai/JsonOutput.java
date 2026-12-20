package app.studybuddy.ai;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 모델 출력 JSON 파싱 도우미. 최상위 구조가 틀리면 ModelOutputException (R14). */
public final class JsonOutput {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private JsonOutput() {
    }

    public static JsonNode parseObject(String raw) {
        if (raw == null) {
            throw new ModelOutputException("empty output");
        }
        String s = raw.strip();
        // 코드 블록 표시(```json ... ```)를 붙여 오는 경우는 벗겨 준다.
        if (s.startsWith("```")) {
            int firstNl = s.indexOf('\n');
            int lastFence = s.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                s = s.substring(firstNl + 1, lastFence).strip();
            }
        }
        JsonNode node;
        try {
            node = JSON.readTree(s);
        } catch (JacksonException e) {
            throw new ModelOutputException("not json");
        }
        if (node == null || !node.isObject()) {
            throw new ModelOutputException("root is not an object");
        }
        return node;
    }

    /** 필수 배열 필드. 없거나 배열이 아니면 스키마 위반. */
    public static List<JsonNode> requireArray(JsonNode obj, String field) {
        JsonNode n = obj.get(field);
        if (n == null || !n.isArray()) {
            throw new ModelOutputException("missing array: " + field);
        }
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode e : n) {
            out.add(e);
        }
        return out;
    }

    /** 문자열 값이면 돌려주고 아니면 null. */
    public static String string(JsonNode obj, String field) {
        JsonNode n = obj == null ? null : obj.get(field);
        return n != null && n.isString() ? n.stringValue() : null;
    }

    /** 정수 값이면 돌려주고 아니면 null. */
    public static Integer integer(JsonNode obj, String field) {
        JsonNode n = obj == null ? null : obj.get(field);
        return n != null && n.isIntegralNumber() && n.canConvertToInt() ? n.intValue() : null;
    }

    /** 문자열 배열이면 돌려주고, 아니거나 문자열이 아닌 원소가 있으면 null. */
    public static List<String> strings(JsonNode obj, String field) {
        JsonNode n = obj == null ? null : obj.get(field);
        if (n == null || !n.isArray()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonNode e : n) {
            if (!e.isString()) {
                return null;
            }
            out.add(e.stringValue());
        }
        return out;
    }

    /** 근거 입력 {chunkId, quote}. 형식이 틀린 원소는 null 값으로 남겨 검증에서 버려지게 한다. */
    public static List<CitationInput> citations(JsonNode obj) {
        JsonNode n = obj == null ? null : obj.get("citations");
        List<CitationInput> out = new ArrayList<>();
        if (n == null || !n.isArray()) {
            return out;
        }
        for (JsonNode e : n) {
            JsonNode id = e.get("chunkId");
            Long chunkId = id != null && id.isIntegralNumber() && id.canConvertToLong() ? id.longValue() : null;
            out.add(new CitationInput(chunkId, string(e, "quote")));
        }
        return out;
    }

    public record CitationInput(Long chunkId, String quote) {
    }
}
