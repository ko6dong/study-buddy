package app.studybuddy.document;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;

import app.studybuddy.support.IntegrationTestBase;
import app.studybuddy.support.TestBeans;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** 끊긴 처리 정리 (명세 4.1, Q6): 생존 신호가 끊긴 자료만 FAILED, 대기 중·이 프로세스가 맡은 자료는 그대로. */
class StaleDocumentSweeperIntegrationTest extends IntegrationTestBase {

    static final Instant NOW = TestBeans.DEFAULT_NOW;

    @Autowired
    StaleDocumentSweeper sweeper;

    @AfterEach
    void releaseTracked() {
        // 이 테스트가 직접 등록한 id 를 풀어 다음 테스트의 대기(awaitIdle)가 막히지 않게 한다.
        ingestTracker.activeIds().forEach(ingestTracker::unregister);
    }

    long insertDoc(String status, Duration age) {
        OffsetDateTime t = NOW.minus(age).atOffset(ZoneOffset.UTC);
        return jdbc.queryForObject("""
                INSERT INTO document (title, original_filename, media_type, size_bytes, content_hash, status,
                                      created_at, updated_at)
                VALUES ('t', 't.txt', 'text/plain', 1, md5(random()::text) || md5(random()::text), ?, ?, ?)
                RETURNING id
                """, Long.class, status, t, t);
    }

    String status(long id) {
        return jdbc.queryForObject("SELECT status || ':' || coalesce(failure_code, '') FROM document WHERE id = ?",
                String.class, id);
    }

    @Test
    void previousRunLeftoversBecomeFailedOnStartup() {
        long processing = insertDoc("PROCESSING", Duration.ofMinutes(4));
        long uploaded = insertDoc("UPLOADED", Duration.ofMinutes(30));
        long ready = insertDoc("READY", Duration.ofDays(3));
        long failed = insertDoc("FAILED", Duration.ofDays(3));

        sweeper.onStartup();

        assertThat(status(processing)).isEqualTo("FAILED:TEXT_EXTRACTION_FAILED");
        assertThat(status(uploaded)).isEqualTo("FAILED:TEXT_EXTRACTION_FAILED");
        assertThat(status(ready)).isEqualTo("READY:");
        assertThat(status(failed)).isEqualTo("FAILED:");
    }

    @Test
    void recentHeartbeatOfAnotherProcessIsKept() {
        // 다른 프로세스(웹/MCP)가 맡아 2분 전에 생존 신호를 보낸 자료
        long processing = insertDoc("PROCESSING", Duration.ofMinutes(2));
        long uploaded = insertDoc("UPLOADED", Duration.ofMinutes(2));

        assertThat(sweeper.sweep()).isZero();

        assertThat(status(processing)).isEqualTo("PROCESSING:");
        assertThat(status(uploaded)).isEqualTo("UPLOADED:");
    }

    @Test
    void queuedDocumentWaitingLongIsNotFailed() {
        // 대기열에서 20분째 기다리는 자료(작업자 둘이 큰 자료를 처리 중). 이 프로세스가 맡고 있다.
        long queued = insertDoc("UPLOADED", Duration.ZERO);
        ingestTracker.register(queued);
        for (int minute = 1; minute <= 20; minute++) {
            clock.set(NOW.plus(Duration.ofMinutes(minute)));
            sweeper.heartbeat();
            sweeper.sweep();
        }
        assertThat(status(queued)).isEqualTo("UPLOADED:");
        OffsetDateTime updated = jdbc.queryForObject("SELECT updated_at FROM document WHERE id = ?",
                OffsetDateTime.class, queued);
        assertThat(updated.toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(20)));
    }

    @Test
    void trackedDocumentIsSkippedEvenWithoutRecentHeartbeat() {
        // 예: 첫 사용 때 임베딩 모델을 내려받느라 아직 첫 배치 전인 자료
        long downloading = insertDoc("PROCESSING", Duration.ofMinutes(15));
        long orphan = insertDoc("PROCESSING", Duration.ofMinutes(15));
        ingestTracker.register(downloading);

        assertThat(sweeper.sweep()).isEqualTo(1);

        assertThat(status(downloading)).isEqualTo("PROCESSING:");
        assertThat(status(orphan)).isEqualTo("FAILED:TEXT_EXTRACTION_FAILED");
    }

    @Test
    void heartbeatStopsAfterProcessingEndsSoLostDocumentIsSweptLater() {
        long id = insertDoc("PROCESSING", Duration.ZERO);
        ingestTracker.register(id);
        clock.set(NOW.plus(Duration.ofMinutes(1)));
        sweeper.heartbeat();
        ingestTracker.unregister(id); // 작업자가 사라짐(생존 신호 끊김)

        clock.set(NOW.plus(Duration.ofMinutes(3)));
        assertThat(sweeper.sweep()).isZero(); // 마지막 신호로부터 2분: 아직
        clock.set(NOW.plus(Duration.ofMinutes(4)).plusSeconds(1));
        assertThat(sweeper.sweep()).isEqualTo(1);
        assertThat(status(id)).isEqualTo("FAILED:TEXT_EXTRACTION_FAILED");
    }

    @Test
    void cancelledBackgroundWorkWritesNothing() throws Exception {
        byte[] big = new byte[20_971_520];
        Arrays.fill(big, (byte) 'a');
        long id = upload("big.txt", big, null).body().get("id").asLong();
        ingestTracker.cancelAll();
        assertThat(ingestTracker.awaitIdle(Duration.ofSeconds(60))).isTrue();
        assertThat(ingestTracker.activeIds()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunk WHERE document_id = ?", Long.class, id))
                .isZero();
        assertThat(status(id)).isIn("UPLOADED:", "PROCESSING:");
    }
}
