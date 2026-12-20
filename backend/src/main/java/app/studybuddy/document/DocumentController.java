package app.studybuddy.document;

import java.io.IOException;

import app.studybuddy.common.PageResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
public class DocumentController {

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DocumentResponse upload(@RequestPart("file") MultipartFile file,
                                   @RequestParam(name = "title", required = false) String title) throws IOException {
        // 크기를 먼저 본다 (R2 검사 순서). 큰 파일을 메모리에 올리기 전에 거른다.
        service.checkSize(file.getSize());
        return service.upload(file.getOriginalFilename(), title, file.getBytes());
    }

    @GetMapping("/documents")
    public PageResponse<DocumentResponse> list(@RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size,
                                               @RequestParam(required = false) String status) {
        return service.list(status, page, size);
    }

    @GetMapping("/documents/{id}")
    public DocumentResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }

    @GetMapping("/documents/{id}/chunks")
    public PageResponse<ChunkResponse> chunks(@PathVariable long id,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return service.chunks(id, page, size);
    }

    @GetMapping("/chunks/{chunkId}")
    public ChunkResponse chunk(@PathVariable long chunkId) {
        return service.chunk(chunkId);
    }
}
