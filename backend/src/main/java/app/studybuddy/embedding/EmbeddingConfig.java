package app.studybuddy.embedding;

import java.nio.file.Path;

import app.studybuddy.config.StudyBuddyProperties;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EmbeddingConfig {

    @Bean
    public EmbeddingService embeddingService(StudyBuddyProperties props) {
        StudyBuddyProperties.Embedding e = props.embedding();
        if ("hash".equalsIgnoreCase(e.provider())) {
            return new HashEmbeddingService();
        }
        Path dir = e.modelDir() != null ? e.modelDir() : Path.of(System.getProperty("user.home"), ".study-buddy", "models");
        return new OnnxE5EmbeddingService(new ModelFiles(dir), e.allowDownload());
    }
}
