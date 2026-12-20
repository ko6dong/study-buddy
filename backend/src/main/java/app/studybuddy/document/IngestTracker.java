package app.studybuddy.document;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * 이 프로세스가 맡은 자료(대기열에 있거나 처리 중인 것)를 기록한다.
 * <ul>
 *   <li>{@link StaleDocumentSweeper#heartbeat()} 가 여기 있는 자료의 updated_at 을 주기적으로 갱신한다
 *       (대기열에서 기다리는 중, 임베딩 모델을 내려받는 중 포함).</li>
 *   <li>{@link StaleDocumentSweeper#sweep()} 은 여기 있는 자료를 건너뛴다.</li>
 *   <li>{@link #cancelAll()}·{@link #awaitIdle(Duration)} 은 종료·테스트 정리용이다.</li>
 * </ul>
 */
@Component
public class IngestTracker {

    private final Map<Long, AtomicBoolean> active = new ConcurrentHashMap<>();

    /** 처리를 예약하기 직전에 부른다. */
    public void register(long documentId) {
        active.put(documentId, new AtomicBoolean(false));
    }

    /** 처리가 끝나면(성공·실패·취소 모두) 부른다. */
    public void unregister(long documentId) {
        active.remove(documentId);
        synchronized (this) {
            notifyAll();
        }
    }

    public List<Long> activeIds() {
        return List.copyOf(active.keySet());
    }

    public boolean isCancelled(long documentId) {
        AtomicBoolean flag = active.get(documentId);
        return flag == null || flag.get();
    }

    /** 자료 하나를 취소 표시한다(자료 삭제). 맡은 자료가 아니면 아무것도 하지 않는다. */
    public void cancel(long documentId) {
        AtomicBoolean flag = active.get(documentId);
        if (flag != null) {
            flag.set(true);
        }
    }

    /** 지금 맡은 자료를 모두 취소 표시한다. 처리기는 다음 단계 전에 DB 에 쓰지 않고 멈춘다. */
    public void cancelAll() {
        active.values().forEach(f -> f.set(true));
    }

    /** 맡은 자료가 모두 끝날 때까지 기다린다. 시간 안에 끝나면 true. */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (this) {
            while (!active.isEmpty()) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return false;
                }
                wait(Math.max(1, Math.min(left / 1_000_000, 100)));
            }
        }
        return true;
    }
}
