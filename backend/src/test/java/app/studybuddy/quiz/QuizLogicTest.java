package app.studybuddy.quiz;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static app.studybuddy.quiz.QuestionType.ESSAY;
import static app.studybuddy.quiz.QuestionType.MULTIPLE_CHOICE;
import static app.studybuddy.quiz.QuestionType.SHORT_ANSWER;
import static org.assertj.core.api.Assertions.assertThat;

class QuizLogicTest {

    @Test
    void ac43_roundRobinAllocation() {
        Map<QuestionType, Integer> t = TypeAllocation.targets(List.of(MULTIPLE_CHOICE, SHORT_ANSWER), 5);
        assertThat(t).containsEntry(MULTIPLE_CHOICE, 3).containsEntry(SHORT_ANSWER, 2);
        assertThat(TypeAllocation.sequence(List.of(MULTIPLE_CHOICE, SHORT_ANSWER), 5, Map.of(), 5))
                .containsExactly(MULTIPLE_CHOICE, SHORT_ANSWER, MULTIPLE_CHOICE, SHORT_ANSWER, MULTIPLE_CHOICE);
    }

    @Test
    void r25_supplementRequestsOnlyMissingTypes() {
        Map<QuestionType, Integer> accepted = new EnumMap<>(QuestionType.class);
        accepted.put(MULTIPLE_CHOICE, 2);
        accepted.put(SHORT_ANSWER, 0);
        accepted.put(ESSAY, 2);
        // count 6, [MC, SA, ESSAY] → 목표 2/2/2, 모자란 것은 SA 2개
        assertThat(TypeAllocation.sequence(List.of(MULTIPLE_CHOICE, SHORT_ANSWER, ESSAY), 6, accepted, 2))
                .containsExactly(SHORT_ANSWER, SHORT_ANSWER);
    }

    @Test
    void ac45_evenlySpacedSelection() {
        List<Integer> seqs = IntStream.range(0, 50).boxed().toList();
        List<Integer> picked = QuizService.evenlySpaced(seqs, 20);
        assertThat(picked).hasSize(20);
        assertThat(picked.subList(0, 5)).containsExactly(0, 2, 5, 7, 10);
        assertThat(picked.get(19)).isEqualTo(47);
        assertThat(QuizService.evenlySpaced(List.of(1, 2, 3), 20)).containsExactly(1, 2, 3);
    }

    @Test
    void ac53_shuffleWithInjectedPermutation() {
        QuizService svc = new QuizService(null, null, null, null, null, n -> new int[] {3, 2, 1, 0}, null, null);
        Candidate c = new Candidate(MULTIPLE_CHOICE, "q", List.of("A", "B", "C", "D"), 0, null, null, null, null, "e",
                List.of(), List.of());
        Candidate s = svc.shuffle(c);
        assertThat(s.options()).containsExactly("D", "C", "B", "A");
        assertThat(s.correctIndex()).isEqualTo(3);
    }
}
