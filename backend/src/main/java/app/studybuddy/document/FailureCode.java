package app.studybuddy.document;

/**
 * 처리 실패 이유. DOCUMENT_TOO_LARGE: 페이지·글자·청크 수 한도 초과(압축 폭탄 포함).
 * PROCESSING_TIMEOUT: 처리 시간 한도(study-buddy.ingest.timeout) 초과.
 */
public enum FailureCode {
    TEXT_EXTRACTION_FAILED, EMPTY_DOCUMENT, EMBEDDING_FAILED, DOCUMENT_TOO_LARGE, PROCESSING_TIMEOUT
}
