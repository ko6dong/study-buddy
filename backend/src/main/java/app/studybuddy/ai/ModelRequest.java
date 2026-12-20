package app.studybuddy.ai;

/**
 * 모델 호출 하나. system/user 는 실제 Claude 에 보내는 프롬프트, task 는 가짜 모델이 쓰는 구조화 입력이다.
 * 같은 task 로 프롬프트를 만들므로 둘은 항상 같은 내용을 가리킨다.
 */
public record ModelRequest(TaskKind kind, String system, String user, Object task) {
}
