package app.studybuddy.document;

import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 원본을 보관하지 않으므로(Q6) 처리 도중 끊긴 자료는 FAILED(TEXT_EXTRACTION_FAILED)로 바꾼다.
 * 웹 서버와 MCP 서버가 같은 DB 를 함께 쓸 수 있어서, 생존 신호(updated_at)가 stale-after 이상 끊긴 자료만 바꾼다.
 */
@Component
public class StaleDocumentSweeper {

    private static final Logger log = LoggerFactory.getLogger(StaleDocumentSweeper.class);

    private final DocumentRepository documents;
    private final TimeSource time;
    private final StudyBuddyProperties props;

    public StaleDocumentSweeper(DocumentRepository documents, TimeSource time, StudyBuddyProperties props) {
        this.documents = documents;
        this.time = time;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        sweep();
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void sweep() {
        int n = documents.failStale(time.now().minus(props.ingest().staleAfter()), time.now());
        if (n > 0) {
            log.info("처리가 끊긴 자료 {}건을 FAILED 로 바꿨습니다.", n);
        }
    }
}
