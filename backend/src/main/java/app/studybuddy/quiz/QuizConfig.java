package app.studybuddy.quiz;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QuizConfig {

    @Bean
    @ConditionalOnMissingBean
    public OptionShuffler optionShuffler() {
        return OptionShuffler.random();
    }
}
