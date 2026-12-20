package app.studybuddy.quiz;

import java.util.List;

import app.studybuddy.ai.ModelOutputException;
import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode j(String s) {
        return json.readTree(s);
    }

    @Test
    void ac55_multipleChoice() {
        JsonNode stored = j("{\"correctIndex\":1}");
        assertThat(AttemptService.gradeChoice(j("{\"selectedIndex\":1}"), stored).correct()).isTrue();
        AttemptService.Grade wrong = AttemptService.gradeChoice(j("{\"selectedIndex\":2}"), stored);
        assertThat(wrong.correct()).isFalse();
        assertThat(wrong.score()).isZero();
        assertThat(wrong.maxScore()).isEqualTo(1);
        assertThat(wrong.gradedBy()).isEqualTo("RULE");
        for (String bad : List.of("{\"selectedIndex\":4}", "{\"selectedIndex\":-1}", "{\"selectedIndex\":null}",
                "{\"text\":\"1\"}", "{\"selectedIndex\":\"1\"}", "{\"selectedIndex\":1.5}")) {
            assertInvalid(() -> AttemptService.gradeChoice(j(bad), stored));
        }
    }

    @Test
    void ac56_shortAnswerNormalization() {
        JsonNode stored = j("{\"text\":\"순환 대기\",\"acceptedAnswers\":[\"Circular Wait\"]}");
        assertThat(AttemptService.gradeShort(j("{\"text\":\" 순환대기. \"}"), stored).correct()).isTrue();
        assertThat(AttemptService.gradeShort(j("{\"text\":\"circular-wait\"}"), stored).correct()).isTrue();
        assertThat(AttemptService.gradeShort(j("{\"text\":\"ＣＩＲＣＵＬＡＲ ＷＡＩＴ\"}"), stored).correct()).isTrue();
        assertThat(AttemptService.gradeShort(j("{\"text\":\"점유 대기\"}"), stored).correct()).isFalse();
    }

    @Test
    void ac57_blankShortAnswerIsWrong_tooLongIsInvalid() {
        JsonNode stored = j("{\"text\":\"순환 대기\",\"acceptedAnswers\":[]}");
        assertThat(AttemptService.gradeShort(j("{\"text\":\"  \"}"), stored).correct()).isFalse();
        assertThat(AttemptService.gradeShort(j("{\"text\":\"...\"}"), stored).correct()).isFalse();
        assertInvalid(() -> AttemptService.gradeShort(j("{\"text\":\"" + "가".repeat(201) + "\"}"), stored));
        assertThat(AttemptService.gradeShort(j("{\"text\":\"" + "가".repeat(200) + "\"}"), stored).correct()).isFalse();
        assertInvalid(() -> AttemptService.gradeShort(j("{\"selectedIndex\":1}"), stored));
    }

    @Test
    void ac59_gradeOutputValidation() {
        List<QuizModels.RubricItem> rubric = List.of(new QuizModels.RubricItem("a", 6), new QuizModels.RubricItem("b", 4));
        assertThat(AttemptService.parseGrade("{\"criteria\":[{\"score\":4,\"feedback\":\"f\"},{\"score\":2,\"feedback\":\"g\"}]}", rubric))
                .extracting(QuizModels.CriterionScore::score).containsExactly(4, 2);
        assertThatThrownBy(() -> AttemptService.parseGrade("{\"criteria\":[{\"score\":7,\"feedback\":\"f\"},{\"score\":2,\"feedback\":\"g\"}]}", rubric))
                .isInstanceOf(ModelOutputException.class);
        assertThatThrownBy(() -> AttemptService.parseGrade("{\"criteria\":[{\"score\":1,\"feedback\":\"f\"}]}", rubric))
                .isInstanceOf(ModelOutputException.class);
        assertThatThrownBy(() -> AttemptService.parseGrade("{\"criteria\":[{\"score\":1,\"feedback\":\"\"},{\"score\":2,\"feedback\":\"g\"}]}", rubric))
                .isInstanceOf(ModelOutputException.class);
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_ANSWER));
    }
}
