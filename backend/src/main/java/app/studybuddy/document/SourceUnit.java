package app.studybuddy.document;

/**
 * 출처 단위 (PDF 페이지, Markdown 구역, TXT 전체). 청크는 이 경계를 넘지 않는다 (R6).
 * section* 은 요약 섹션(R18) 정보다.
 */
public record SourceUnit(Integer page, String headingPath, String text,
                         int sectionSeq, String sectionTitle, String sectionPath) {
}
