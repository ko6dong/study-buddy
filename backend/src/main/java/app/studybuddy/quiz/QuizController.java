package app.studybuddy.quiz;

import app.studybuddy.common.PageResponse;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 연습문제 (3.8) */
@RestController
@RequestMapping("/api")
public class QuizController {

    private final QuizService quizzes;
    private final AttemptService attempts;

    public QuizController(QuizService quizzes, AttemptService attempts) {
        this.quizzes = quizzes;
        this.attempts = attempts;
    }

    @PostMapping("/quizzes")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizModels.QuizResponse create(@RequestBody QuizModels.CreateRequest req) {
        return quizzes.create(req);
    }

    @GetMapping("/quizzes")
    public PageResponse<QuizModels.QuizResponse> list(@RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        return quizzes.list(page, size);
    }

    @GetMapping("/quizzes/{id}")
    public QuizModels.QuizResponse get(@PathVariable long id) {
        return quizzes.get(id);
    }

    @DeleteMapping("/quizzes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        quizzes.delete(id);
    }

    @GetMapping("/questions/{id}")
    public QuizModels.QuestionView question(@PathVariable long id) {
        return quizzes.question(id);
    }

    @PostMapping("/questions/{id}/attempts")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizModels.AttemptResponse submit(@PathVariable long id, @RequestBody JsonNode body) {
        return attempts.submit(id, body);
    }

    @GetMapping("/questions/{id}/attempts")
    public PageResponse<QuizModels.AttemptRecord> attempts(@PathVariable long id,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        return attempts.attempts(id, page, size);
    }
}
