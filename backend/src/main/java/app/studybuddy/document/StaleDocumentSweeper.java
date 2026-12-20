package app.studybuddy.document;

import java.time.OffsetDateTime;
import java.util.List;

import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 끊긴 처리 정리 (4.1, Q6). 원본을 보관하지 않으므로 처리하던 프로세스가 사라진 자료는 다시 처리할 수 없어
 * FAILED(TEXT_EXTRACTION_FAILED)로 바꾼다.
 * <p>
 * 웹 서버와 MCP 서버가 같은 DB 를 함께 쓸 수 있으므로 "이 프로세스가 맡지 않은 자료"만으로는 판단하지 않는다.
 * 대신 살아 있는 프로세스는 자기가 맡은 자료(대기열의 UPLOADED 와 처리 중인 PROCESSING 모두)의 updated_at 을
 * {@code ingest.heartbeat} 마다 갱신한다(생존 신호). 정리는 기동 직후와 {@code ingest.heartbeat} 마다 돌며,
 * 생존 신호가 {@code ingest.stale-after} 넘게 끊긴 UPLOADED/PROCESSING 자료만 바꾼다. 따라서
 * <ul>
 *   <li>대기열에서 오래 기다리는 자료, 첫 사용 때 임베딩 모델을 내려받는 동안의 자료는 바뀌지 않는다.</li>
 *   <li>이전 실행에서 남은 자료는 마지막 생존 신호로부터 stale-after 가 지나면(재시작 직후 또는 늦어도 그만큼 뒤) 바뀐다.</li>
 * </ul>
 */
@Component
public class StaleDocumentSweeper {

    private static final Logger log = LoggerFactory.getLogger(StaleDocumentSweeper.class);

    private final DocumentRepository documents;
    private final IngestTracker tracker;
    private final TimeSource time;
    private final StudyBuddyProperties props;

    public StaleDocumentSweeper(DocumentRepository documents, IngestTracker tracker, TimeSource time,
                                StudyBuddyProperties props) {
        this.documents = documents;
        this.tracker = tracker;
        this.time = time;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        sweep();
    }

    /** 이 프로세스가 맡은 자료의 생존 신호. */
    @Scheduled(fixedDelayString = "${study-buddy.ingest.heartbeat:PT1M}",
            initialDelayString = "${study-buddy.ingest.heartbeat:PT1M}")
    public void heartbeat() {
        List<Long> ids = tracker.activeIds();
        if (!ids.isEmpty()) {
            documents.touchAll(ids, time.now());
        }
    }

    /** 생존 신호가 끊긴 UPLOADED/PROCESSING 자료를 FAILED 로. 이 프로세스가 맡은 자료는 건너뛴다. */
    @Scheduled(fixedDelayString = "${study-buddy.ingest.heartbeat:PT1M}",
            initialDelayString = "${study-buddy.ingest.heartbeat:PT1M}")
    public int sweep() {
        OffsetDateTime now = time.now();
        int n = documents.failStale(now.minus(props.ingest().staleAfter()), now, tracker.activeIds());
        if (n > 0) {
            log.info("처리가 끊긴 자료 {}건을 FAILED 로 바꿨습니다.", n);
        }
        return n;
    }
}
