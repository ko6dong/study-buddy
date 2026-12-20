package app.studybuddy.review;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.review.Leitner.State;
import app.studybuddy.review.Leitner.Status;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LeitnerTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void ac63_firstWrongCreatesBoxOne() {
        assertThat(Leitner.apply(Optional.empty(), false, d("2026-12-20")))
                .contains(new State(1, Status.ACTIVE, d("2026-12-21"), 1));
    }

    @Test
    void ac64_correctWithoutItemCreatesNothing() {
        assertThat(Leitner.apply(Optional.empty(), true, d("2026-12-20"))).isEmpty();
    }

    @Test
    void ac65_fiveCorrectOnDueDatesMaster() {
        Optional<State> s = Optional.of(new State(1, Status.ACTIVE, d("2026-12-21"), 1));
        s = Leitner.apply(s, true, d("2026-12-21"));
        assertThat(s).contains(new State(2, Status.ACTIVE, d("2026-12-24"), 1));
        s = Leitner.apply(s, true, d("2026-12-24"));
        assertThat(s).contains(new State(3, Status.ACTIVE, d("2026-12-31"), 1));
        s = Leitner.apply(s, true, d("2026-12-31"));
        assertThat(s).contains(new State(4, Status.ACTIVE, d("2027-01-14"), 1));
        s = Leitner.apply(s, true, d("2027-01-14"));
        assertThat(s).contains(new State(5, Status.ACTIVE, d("2027-02-13"), 1));
        s = Leitner.apply(s, true, d("2027-02-13"));
        assertThat(s).contains(new State(5, Status.MASTERED, null, 1));
    }

    @Test
    void ac66_correctBeforeDueChangesNothing() {
        Optional<State> s = Optional.of(new State(2, Status.ACTIVE, d("2026-12-24"), 1));
        assertThat(Leitner.apply(s, true, d("2026-12-22"))).isEqualTo(s);
        assertThat(Leitner.isDue(s, d("2026-12-22"))).isFalse();
        assertThat(Leitner.isDue(s, d("2026-12-24"))).isTrue();
    }

    @Test
    void ac67_wrongBeforeDueResetsToBoxOne() {
        Optional<State> s = Optional.of(new State(4, Status.ACTIVE, d("2027-01-14"), 1));
        assertThat(Leitner.apply(s, false, d("2026-12-22"))).contains(new State(1, Status.ACTIVE, d("2026-12-23"), 2));
    }

    @Test
    void ac68_mastered() {
        Optional<State> m = Optional.of(new State(5, Status.MASTERED, null, 3));
        assertThat(Leitner.apply(m, true, d("2027-03-01"))).isEqualTo(m);
        assertThat(Leitner.apply(m, false, d("2027-03-01"))).contains(new State(1, Status.ACTIVE, d("2027-03-02"), 4));
        assertThat(Leitner.isDue(m, d("2027-03-01"))).isFalse();
    }

    @Test
    void ac70_todayUsesSeoulZone() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-20T15:30:00Z"), ZoneOffset.UTC);
        StudyBuddyProperties props = new StudyBuddyProperties("Asia/Seoul", null, null, null, null, null, null, null, null);
        LocalDate today = new TimeSource(clock, props).today();
        assertThat(today).isEqualTo(d("2026-12-21"));
        assertThat(Leitner.apply(Optional.empty(), false, today).get().dueDate()).isEqualTo(d("2026-12-22"));
    }
}
