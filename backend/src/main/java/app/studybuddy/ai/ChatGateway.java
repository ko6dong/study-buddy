package app.studybuddy.ai;

/** 모델 호출 추상화. 응답은 JSON 텍스트(검증 전). */
public interface ChatGateway {

    /**
     * @throws TransientModelException 시간 초과, HTTP 429, 5xx (재시도 대상, R15)
     * @throws ModelCallException 그 밖의 호출 실패 (재시도하지 않음)
     */
    String call(ModelRequest request);

    ModelMode mode();

    /** REAL 일 때 설정된 모델 이름, FAKE 면 null */
    String modelName();
}
