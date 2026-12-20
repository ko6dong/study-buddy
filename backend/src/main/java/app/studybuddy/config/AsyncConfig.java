package app.studybuddy.config;

import java.util.concurrent.Executor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class AsyncConfig {

    /**
     * 자료 처리(추출·청크·임베딩)용. 임베딩이 CPU 를 많이 써서 동시 처리 수를 줄인다.
     * 대기열의 작업은 원본 바이트(최대 20MB)를 들고 있으므로 작게 둔다(기본 16). 가득 차면
     * TaskRejectedException → 업로드가 503 INGEST_BUSY.
     */
    @Bean(name = "ingestExecutor")
    public Executor ingestExecutor(StudyBuddyProperties props) {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(2);
        ex.setQueueCapacity(Math.max(1, props.ingest().queueCapacity()));
        ex.setThreadNamePrefix("ingest-");
        ex.initialize();
        return ex;
    }
}
