package app.studybuddy.support;

import java.time.Instant;

import app.studybuddy.ai.Sleeper;
import app.studybuddy.quiz.OptionShuffler;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class TestBeans {

    /** 기준일 2026-12-20 (서울 10:00) */
    public static final Instant DEFAULT_NOW = Instant.parse("2026-12-20T01:00:00Z");

    /** MockMvc 요청은 브라우저의 같은 출처 요청처럼 Host 와 X-Study-Buddy 헤더를 단다 (LocalRequestGuard). */
    @Bean
    public MockMvcBuilderCustomizer localBrowserRequests() {
        return b -> b.defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/")
                .header("Host", "localhost:8080").header("X-Study-Buddy", "1"));
    }

    @Bean
    @Primary
    public MutableClock testClock() {
        return new MutableClock(DEFAULT_NOW);
    }

    @Bean
    @Primary
    public ScriptedChatGateway scriptedChatGateway() {
        return new ScriptedChatGateway();
    }

    @Bean
    @Primary
    public Sleeper noSleep() {
        return d -> {
        };
    }

    @Bean
    @Primary
    public SwitchableShuffler switchableShuffler() {
        return new SwitchableShuffler();
    }

    /** 기본은 섞지 않음(항등). 테스트가 바꿔 끼운다. */
    public static class SwitchableShuffler implements OptionShuffler {
        private volatile OptionShuffler delegate = SwitchableShuffler::identity;

        public void set(OptionShuffler s) {
            delegate = s;
        }

        public void reset() {
            delegate = SwitchableShuffler::identity;
        }

        static int[] identity(int n) {
            int[] p = new int[n];
            for (int i = 0; i < n; i++) {
                p[i] = i;
            }
            return p;
        }

        @Override
        public int[] permutation(int n) {
            return delegate.permutation(n);
        }
    }
}
