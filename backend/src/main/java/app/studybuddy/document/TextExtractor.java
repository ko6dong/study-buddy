package app.studybuddy.document;

import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * 형식별 텍스트 추출과 섹션 판정 (R5, R18).
 * <p>
 * 한도({@link Limits}): PDF 페이지 수, 추출 글자 수, PDFBox 메모리. 넘으면 {@link TooLargeException}.
 * 압축 폭탄(작은 PDF 가 수억 글자로 풀리는 것)을 막으려고 PDF 글자는 페이지를 다 모으기 전에 글리프 단위로 센다.
 * {@link Limits#checkpoint()} 는 페이지·글리프 묶음마다 불러 취소·시간 초과를 알린다.
 */

public final class TextExtractor {

    static final String PREFACE = "머리말";
    static final String BODY = "본문";
    static final int PDF_SECTION_PAGES = 10;
    /** 제목·경로 길이 상한 (DB 컬럼 VARCHAR(1000)). 아주 긴 제목 줄 때문에 저장이 실패하지 않게 자른다. */
    static final int TITLE_MAX = 200;
    static final int PATH_MAX = 1000;

    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})");

    private TextExtractor() {
    }

    /**
     * @param maxPages       PDF 최대 페이지 수
     * @param maxChars       추출 글자(char) 수 상한. MD·TXT 는 디코딩한 글자 수, PDF 는 뽑은 글자 수
     * @param pdfMemoryBytes PDFBox 스트림 캐시 메모리 상한
     * @param checkpoint     취소·시간 초과면 예외를 던진다 (예외는 그대로 전파된다)
     */
    public record Limits(int maxPages, long maxChars, long pdfMemoryBytes, Runnable checkpoint) {
        public static final Limits DEFAULT = new Limits(2000, 5_000_000L, 256L << 20, () -> {
        });
    }

    /** 자료가 한도를 넘음 → FAILED DOCUMENT_TOO_LARGE. */
    public static final class TooLargeException extends ExtractionException {
        public TooLargeException(String message) {
            super(message, null);
        }
    }

    public static ExtractedDocument extract(MediaKind kind, byte[] bytes) throws ExtractionException {
        return extract(kind, bytes, Limits.DEFAULT);
    }

    public static ExtractedDocument extract(MediaKind kind, byte[] bytes, Limits limits) throws ExtractionException {
        return switch (kind) {
            case PDF -> pdf(bytes, limits);
            case MARKDOWN -> markdown(capped(utf8(bytes), limits));
            case TEXT -> text(capped(utf8(bytes), limits));
        };
    }

    private static String capped(String s, Limits limits) throws TooLargeException {
        if (s.length() > limits.maxChars()) {
            throw new TooLargeException("text has " + s.length() + " chars (max " + limits.maxChars() + ")");
        }
        return s;
    }

    private static String utf8(byte[] bytes) throws ExtractionException {
        try {
            return normalizeNewlines(FileTypeDetector.decodeUtf8(bytes));
        } catch (CharacterCodingException e) {
            throw new ExtractionException("UTF-8 decoding failed", e);
        }
    }

    static String normalizeNewlines(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ---- TXT ----

    static ExtractedDocument text(String s) {
        return new ExtractedDocument(List.of(new SourceUnit(null, null, s, 0, BODY, null)), null);
    }

    // ---- Markdown ----

    static ExtractedDocument markdown(String s) {
        List<SourceUnit> units = new ArrayList<>();
        // 제목 스택: index = level-1
        String[] stack = new String[6];
        StringBuilder body = new StringBuilder();
        String currentPath = null;
        int sectionSeq = 0;
        String sectionTitle = PREFACE;
        String sectionPath = null;
        boolean anySectionHeading = false;
        String fence = null;

        for (String line : s.split("\n", -1)) {
            Matcher fm = FENCE.matcher(line);
            if (fence != null) {
                if (fm.find() && fm.group(1).charAt(0) == fence.charAt(0) && fm.group(1).length() >= fence.length()) {
                    fence = null;
                }
                body.append(line).append('\n');
                continue;
            }
            if (fm.find()) {
                fence = fm.group(1);
                body.append(line).append('\n');
                continue;
            }
            Heading h = atxHeading(line);
            if (h == null) {
                body.append(line).append('\n');
                continue;
            }
            // 제목: 앞 구역을 닫는다.
            flush(units, body, currentPath, sectionSeq, sectionTitle, sectionPath);
            int level = h.level();
            String title = clip(h.title(), TITLE_MAX);
            stack[level - 1] = title;
            for (int i = level; i < 6; i++) {
                stack[i] = null;
            }
            currentPath = join(stack, 6);
            if (level <= 2) {
                if (anySectionHeading || !units.isEmpty()) {
                    sectionSeq++;
                }
                anySectionHeading = true;
                sectionTitle = title.isEmpty() ? "(제목 없음)" : title;
                sectionPath = join(stack, 2);
            }
        }
        flush(units, body, currentPath, sectionSeq, sectionTitle, sectionPath);
        return new ExtractedDocument(units, null);
    }

    record Heading(int level, String title) {
    }

    /**
     * ATX 제목 줄이면 단계와 제목(닫는 # 과 앞뒤 공백 제거), 아니면 null.
     * 예전 정규식 {@code ^ {0,3}(#{1,6})(?:[ \t]+(.*?))?[ \t]*$} + 닫는 # 제거 {@code (?:^|[ \t]+)#+$} 와 결과가 같고,
     * 줄을 한 번만 훑어 선형 시간이다 (긴 공백 줄로 수 초씩 걸리던 ReDoS 방지).
     */
    static Heading atxHeading(String line) {
        int n = line.length();
        int i = 0;
        while (i < n && i < 3 && line.charAt(i) == ' ') {
            i++;
        }
        int hashStart = i;
        while (i < n && line.charAt(i) == '#') {
            i++;
        }
        int level = i - hashStart;
        if (level < 1 || level > 6) {
            return null;
        }
        for (int k = i; k < n; k++) {
            if (isRegexLineTerminator(line.charAt(k))) {
                return null; // 예전 정규식의 '.' 이 받지 않던 문자
            }
        }
        if (i == n) {
            return new Heading(level, "");
        }
        if (!isSpaceOrTab(line.charAt(i))) {
            return null; // "#제목", "#######"
        }
        int end = n;
        while (end > i && isSpaceOrTab(line.charAt(end - 1))) {
            end--;
        }
        int start = i;
        while (start < end && isSpaceOrTab(line.charAt(start))) {
            start++;
        }
        return new Heading(level, stripClosingHashes(line.substring(start, end)).strip());
    }

    /** 끝의 # 묶음이 전체이거나 앞에 공백·탭이 있으면 그 공백과 함께 뗀다. */
    static String stripClosingHashes(String s) {
        int end = s.length();
        int j = end;
        while (j > 0 && s.charAt(j - 1) == '#') {
            j--;
        }
        if (j == end) {
            return s;
        }
        if (j == 0) {
            return "";
        }
        int k = j;
        while (k > 0 && isSpaceOrTab(s.charAt(k - 1))) {
            k--;
        }
        return k == j ? s : s.substring(0, k);
    }

    private static boolean isSpaceOrTab(char c) {
        return c == ' ' || c == '\t';
    }

    private static boolean isRegexLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }

    private static void flush(List<SourceUnit> units, StringBuilder body, String path,
                              int sectionSeq, String sectionTitle, String sectionPath) {
        String text = body.toString();
        body.setLength(0);
        if (!text.isBlank()) {
            units.add(new SourceUnit(null, path, text, sectionSeq, sectionTitle, sectionPath));
        }
    }

    static String clip(String s, int maxCodePoints) {
        if (s == null || s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, maxCodePoints - 1)).strip() + "\u2026";
    }

    private static String join(String[] stack, int depth) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < depth; i++) {
            if (stack[i] != null && !stack[i].isEmpty()) {
                parts.add(stack[i]);
            }
        }
        return parts.isEmpty() ? null : clip(String.join(" > ", parts), PATH_MAX);
    }

    // ---- PDF ----

    static ExtractedDocument pdf(byte[] bytes) throws ExtractionException {
        return pdf(bytes, Limits.DEFAULT);
    }

    static ExtractedDocument pdf(byte[] bytes, Limits limits) throws ExtractionException {
        CountingStripper stripper = null;
        try (PDDocument doc = Loader.loadPDF(bytes, "", null, null,
                MemoryUsageSetting.setupMainMemoryOnly(limits.pdfMemoryBytes()).streamCache)) {
            if (doc.isEncrypted()) {
                throw new ExtractionException("encrypted PDF", null);
            }
            int pages = doc.getNumberOfPages();
            if (pages > limits.maxPages()) {
                throw new TooLargeException("PDF has " + pages + " pages (max " + limits.maxPages() + ")");
            }
            List<PdfSection> sections = outlineSections(doc, pages);
            if (sections.isEmpty()) {
                sections = fixedSections(pages);
            }
            stripper = new CountingStripper(limits);
            stripper.setSortByPosition(true);
            List<SourceUnit> units = new ArrayList<>();
            long chars = 0;
            for (int p = 1; p <= pages; p++) {
                checkpoint(limits);
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = normalizeNewlines(stripper.getText(doc));
                stripper.throwIfStopped();
                chars += text.length();
                if (chars > limits.maxChars()) {
                    throw new TooLargeException("PDF text exceeds " + limits.maxChars() + " chars");
                }
                if (text.isBlank()) {
                    continue;
                }
                int idx = sectionIndex(sections, p);
                PdfSection sec = sections.get(idx);
                units.add(new SourceUnit(p, null, text, idx, sec.title(), null));
            }
            return new ExtractedDocument(units, pages);
        } catch (ExtractionException e) {
            throw e;
        } catch (Aborted e) {
            throw e.cause;
        } catch (GlyphLimit e) {
            throw new TooLargeException("PDF text exceeds " + limits.maxChars() + " chars");
        } catch (Exception e) {
            if (stripper != null && stripper.stop != null) {
                // PDFBox 가 중단 예외를 감싸거나 삼킨 경우
                if (stripper.stop instanceof Aborted a) {
                    throw a.cause;
                }
                throw new TooLargeException("PDF text exceeds " + limits.maxChars() + " chars");
            }
            throw new ExtractionException("PDF extraction failed", e);
        }
    }

    private static void checkpoint(Limits limits) {
        try {
            limits.checkpoint().run();
        } catch (RuntimeException e) {
            throw new Aborted(e);
        }
    }

    /** checkpoint 가 던진 예외(취소·시간 초과)를 PDFBox 를 거쳐 그대로 꺼내기 위한 포장. */
    private static final class Aborted extends RuntimeException {
        final RuntimeException cause;

        Aborted(RuntimeException cause) {
            super(null, null, false, false);
            this.cause = cause;
        }
    }

    private static final class GlyphLimit extends RuntimeException {
        GlyphLimit() {
            super(null, null, false, false);
        }
    }

    /**
     * 글리프를 쌓는 동안 센다. 한 페이지에 수백만 글리프가 있는 압축 폭탄도 페이지 텍스트를 다 만들기 전에 멈춘다.
     * 4096 글리프마다 checkpoint 를 부른다.
     */
    private static final class CountingStripper extends PDFTextStripper {
        private final Limits limits;
        private long glyphs;
        RuntimeException stop;

        CountingStripper(Limits limits) {
            this.limits = limits;
        }

        @Override
        protected void processTextPosition(TextPosition text) {
            if (stop != null) {
                throw stop;
            }
            glyphs++;
            if (glyphs > limits.maxChars()) {
                stop = new GlyphLimit();
                throw stop;
            }
            if ((glyphs & 4095) == 0) {
                try {
                    checkpoint(limits);
                } catch (Aborted a) {
                    stop = a;
                    throw a;
                }
            }
            super.processTextPosition(text);
        }

        void throwIfStopped() {
            if (stop != null) {
                throw stop;
            }
        }
    }

    record PdfSection(int startPage, String title) {
    }

    static List<PdfSection> fixedSections(int pages) {
        List<PdfSection> out = new ArrayList<>();
        for (int start = 1; start <= Math.max(pages, 1); start += PDF_SECTION_PAGES) {
            int end = Math.min(start + PDF_SECTION_PAGES - 1, Math.max(pages, 1));
            out.add(new PdfSection(start, "p." + start + "\u2013" + end));
        }
        return out;
    }

    private static List<PdfSection> outlineSections(PDDocument doc, int pages) {
        PDDocumentOutline outline = doc.getDocumentCatalog().getDocumentOutline();
        if (outline == null) {
            return List.of();
        }
        TreeMap<Integer, String> byPage = new TreeMap<>();
        try {
            for (PDOutlineItem item : outline.children()) {
                PDPage page = item.findDestinationPage(doc);
                if (page == null) {
                    continue;
                }
                int index = doc.getPages().indexOf(page);
                if (index < 0) {
                    continue;
                }
                String title = item.getTitle() == null || item.getTitle().isBlank() ? "(제목 없음)" : clip(item.getTitle().strip(), TITLE_MAX);
                byPage.putIfAbsent(index + 1, title);
            }
        } catch (Exception e) {
            return List.of();
        }
        if (byPage.isEmpty()) {
            return List.of();
        }
        List<PdfSection> out = new ArrayList<>();
        if (byPage.firstKey() > 1) {
            out.add(new PdfSection(1, PREFACE));
        }
        byPage.forEach((p, t) -> out.add(new PdfSection(p, t)));
        out.sort(Comparator.comparingInt(PdfSection::startPage));
        return out;
    }

    private static int sectionIndex(List<PdfSection> sections, int page) {
        int idx = 0;
        for (int i = 0; i < sections.size(); i++) {
            if (sections.get(i).startPage() <= page) {
                idx = i;
            }
        }
        return idx;
    }
}
