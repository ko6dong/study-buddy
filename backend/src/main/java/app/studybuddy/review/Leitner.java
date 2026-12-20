package app.studybuddy.review;

import java.time.LocalDate;
import java.util.Optional;

/** 라이트너 5상자 (R37~R39). 순수 함수. */
public final class Leitner {

    public static final int MAX_BOX = 5;
    /** 상자별 다음 복습까지 날짜 수 (index = box) */
    private static final int[] INTERVAL_DAYS = {0, 1, 3, 7, 14, 30};

    public enum Status {
        ACTIVE, MASTERED
    }

    public record State(int box, Status status, LocalDate dueDate, int wrongCount) {
    }

    private Leitner() {
    }

    public static int intervalDays(int box) {
        return INTERVAL_DAYS[box];
    }

    /** 기한 도래 여부: ACTIVE 이고 due ≤ today (R40 의 is_review 판정에도 쓴다). */
    public static boolean isDue(Optional<State> current, LocalDate today) {
        return current.isPresent() && current.get().status() == Status.ACTIVE
                && !current.get().dueDate().isAfter(today);
    }

    public static Optional<State> apply(Optional<State> current, boolean correct, LocalDate today) {
        if (!correct) {
            // R38: 없으면 생성, 있으면(ACTIVE/MASTERED) box 1 로
            int wrong = current.map(s -> s.wrongCount() + 1).orElse(1);
            return Optional.of(new State(1, Status.ACTIVE, today.plusDays(intervalDays(1)), wrong));
        }
        if (current.isEmpty()) {
            return Optional.empty(); // R39: 항목이 없으면 만들지 않는다
        }
        State s = current.get();
        if (s.status() == Status.MASTERED || s.dueDate().isAfter(today)) {
            return current; // MASTERED 이거나 기한 전 정답: 그대로
        }
        if (s.box() >= MAX_BOX) {
            return Optional.of(new State(MAX_BOX, Status.MASTERED, null, s.wrongCount()));
        }
        int next = s.box() + 1;
        return Optional.of(new State(next, Status.ACTIVE, today.plusDays(intervalDays(next)), s.wrongCount()));
    }
}
