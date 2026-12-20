package app.studybuddy.review;

import app.studybuddy.common.PageResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 복습 (3.9) */
@RestController
@RequestMapping("/api/reviews")
public class ReviewController {

    private final ReviewService service;

    public ReviewController(ReviewService service) {
        this.service = service;
    }

    @GetMapping("/due")
    public ReviewService.DueResponse due(@RequestParam(required = false) Integer limit) {
        return service.due(limit);
    }

    @GetMapping
    public PageResponse<ReviewService.ReviewItem> list(@RequestParam(required = false) String status,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "20") int size) {
        return service.list(status, page, size);
    }
}
