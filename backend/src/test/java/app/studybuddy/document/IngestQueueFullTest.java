package app.studybuddy.document;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.TimeSource;
import app.studybuddy.config.StudyBuddyProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 보안 검토: 처리 대기열이 가득 차면 업로드를 되돌리고 503 INGEST_BUSY. */
class IngestQueueFullTest {

    @Test
    void rejectedTaskRollsBackUploadWith503() {
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentIngestor ingestor = mock(DocumentIngestor.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0))
                .doInTransaction(mock(TransactionStatus.class)));
        when(documents.findByHash(anyString())).thenReturn(Optional.empty());
        when(documents.insertUploaded(anyString(), anyString(), anyString(), anyLong(), anyString(), any()))
                .thenReturn(7L);
        var now = Instant.parse("2026-12-20T01:00:00Z").atOffset(ZoneOffset.UTC);
        when(documents.findById(7L)).thenReturn(Optional.of(new DocumentRow(7, "t", "t.txt", "text/plain", 10, "h",
                DocumentStatus.UPLOADED, null, null, null, now, now)));
        doThrow(new TaskRejectedException("queue full")).when(ingestor).processAsync(anyLong(), any(), any());
        StudyBuddyProperties props = new StudyBuddyProperties("Asia/Seoul",
                new StudyBuddyProperties.Upload(20_971_520), null, null, null, null, null, null, null);
        IngestTracker tracker = new IngestTracker();
        DocumentService service = new DocumentService(documents, mock(ChunkRepository.class), ingestor, tracker, tx,
                new TimeSource(Clock.systemUTC(), props), props);

        assertThatThrownBy(() -> service.upload("t.txt", null, "본문입니다.".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INGEST_BUSY);
                    assertThat(e.code().status().value()).isEqualTo(503);
                    assertThat(e.getMessage()).contains("잠시 뒤");
                });
        verify(documents).delete(7L);
        verify(documents, never()).markFailed(anyLong(), any(), any(), any());
        assertThat(tracker.activeIds()).isEmpty();
    }
}
