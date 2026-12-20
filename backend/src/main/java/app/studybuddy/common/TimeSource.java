package app.studybuddy.common;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import app.studybuddy.config.StudyBuddyProperties;
import org.springframework.stereotype.Component;

/** 기준일(today)과 응답 시각을 설정 시간대로 계산한다 (R36). */
@Component
public class TimeSource {

    private final Clock clock;
    private final ZoneId zone;

    public TimeSource(Clock clock, StudyBuddyProperties props) {
        this.clock = clock;
        this.zone = ZoneId.of(props.zone());
    }

    public OffsetDateTime now() {
        return OffsetDateTime.now(clock.withZone(zone));
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    public ZoneId zone() {
        return zone;
    }

    public OffsetDateTime toZone(OffsetDateTime t) {
        return t == null ? null : t.atZoneSameInstant(zone).toOffsetDateTime();
    }
}
