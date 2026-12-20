package app.studybuddy.ai;

import java.time.Duration;

/** 재시도 대기 (테스트에서 바꿔 끼운다). */
@FunctionalInterface
public interface Sleeper {

    void sleep(Duration d) throws InterruptedException;
}
