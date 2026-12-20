package app.studybuddy.generation;

import app.studybuddy.common.PageResponse;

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

/** 요약본(3.6)·족보(3.7) */
@RestController
@RequestMapping("/api")
public class GenerationController {

    private final SummaryService summaries;
    private final CheatsheetService cheatsheets;

    public GenerationController(SummaryService summaries, CheatsheetService cheatsheets) {
        this.summaries = summaries;
        this.cheatsheets = cheatsheets;
    }

    @PostMapping("/summaries")
    @ResponseStatus(HttpStatus.CREATED)
    public SummaryModels.Response createSummary(@RequestBody SummaryModels.CreateRequest req) {
        return summaries.create(req);
    }

    @GetMapping("/summaries")
    public PageResponse<SummaryModels.Response> listSummaries(@RequestParam(required = false) Long documentId,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "20") int size) {
        return summaries.list(documentId, page, size);
    }

    @GetMapping("/summaries/{id}")
    public SummaryModels.Response getSummary(@PathVariable long id) {
        return summaries.get(id);
    }

    @DeleteMapping("/summaries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSummary(@PathVariable long id) {
        summaries.delete(id);
    }

    @PostMapping("/cheatsheets")
    @ResponseStatus(HttpStatus.CREATED)
    public CheatsheetModels.Response createCheatsheet(@RequestBody CheatsheetModels.CreateRequest req) {
        return cheatsheets.create(req);
    }

    @GetMapping("/cheatsheets")
    public PageResponse<CheatsheetModels.Response> listCheatsheets(@RequestParam(required = false) Long documentId,
                                                                    @RequestParam(defaultValue = "0") int page,
                                                                    @RequestParam(defaultValue = "20") int size) {
        return cheatsheets.list(documentId, page, size);
    }

    @GetMapping("/cheatsheets/{id}")
    public CheatsheetModels.Response getCheatsheet(@PathVariable long id) {
        return cheatsheets.get(id);
    }

    @DeleteMapping("/cheatsheets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCheatsheet(@PathVariable long id) {
        cheatsheets.delete(id);
    }
}
