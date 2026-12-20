package app.studybuddy.config;

import java.util.concurrent.Executor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class AsyncConfig {

    /** 자료 처리(추출·청크·임베딩)용. 임베딩이 CPU 를 많이 써서 동시 처리 수를 줄인다. */
    @Bean(name = "ingestExecutor")
    public Executor ingestExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(2);
        ex.setQueueCapacity(1000);
        ex.setThreadNamePrefix("ingest-");
        ex.initialize();
        return ex;
    }
}
