package app.studybuddy.ai;

import java.util.Optional;

/** API 키는 환경변수 ANTHROPIC_API_KEY 에서만 읽는다 (R16). 설정 파일·로그·응답·DB 에 쓰지 않는다. */
@FunctionalInterface
public interface ApiKeySource {

    Optional<String> apiKey();

    static ApiKeySource fromEnvironment() {
        return () -> normalize(System.getenv("ANTHROPIC_API_KEY"));
    }

    /** 없거나 공백이면 empty (→ FAKE). */
    static Optional<String> normalize(String raw) {
        return Optional.ofNullable(raw).filter(k -> !k.isBlank()).map(String::strip);
    }
}
