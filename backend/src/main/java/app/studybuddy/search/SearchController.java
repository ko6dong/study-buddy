package app.studybuddy.search;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SearchController {

    private final SearchService service;

    public SearchController(SearchService service) {
        this.service = service;
    }

    @GetMapping("/search")
    public SearchService.SearchResponse search(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) List<Long> documentIds,
                                               @RequestParam(required = false) Integer topK) {
        return service.search(q, documentIds, topK);
    }
}
