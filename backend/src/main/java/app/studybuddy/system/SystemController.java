package app.studybuddy.system;

import app.studybuddy.ai.ModelInvoker;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.embedding.EmbeddingService;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 시스템 상태 (3.10). API 키 값이나 그 일부는 넣지 않는다. */
@RestController
public class SystemController {

    public record Status(String modelMode, String chatModel, String embeddingModel, int embeddingDimensions,
                         long maxUploadBytes, String zone) {
    }

    private final ModelInvoker model;
    private final EmbeddingService embeddings;
    private final StudyBuddyProperties props;

    public SystemController(ModelInvoker model, EmbeddingService embeddings, StudyBuddyProperties props) {
        this.model = model;
        this.embeddings = embeddings;
        this.props = props;
    }

    @GetMapping("/api/system/status")
    public Status status() {
        return new Status(model.mode().name(), model.modelName(), embeddings.modelName(), embeddings.dimensions(),
                props.upload().maxBytes(), props.zone());
    }
}
