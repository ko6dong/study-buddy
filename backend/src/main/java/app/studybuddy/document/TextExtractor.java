package app.studybuddy.document;

import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;

/** 형식별 텍스트 추출과 섹션 판정 (R5, R18). */
public final class TextExtractor {

    static final String PREFACE = "머리말";
    static final String BODY = "본문";
    static final int PDF_SECTION_PAGES = 10;

    private static final Pattern ATX_HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?[ \\t]*$");
    private static final Pattern CLOSING_HASHES = Pattern.compile("(?:^|[ \\t]+)#+$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})");

    private TextExtractor() {
    }

    public static ExtractedDocument extract(MediaKind kind, byte[] bytes) throws ExtractionException {
        return switch (kind) {
            case PDF -> pdf(bytes);
            case MARKDOWN -> markdown(utf8(bytes));
            case TEXT -> text(utf8(bytes));
        };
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
            Matcher hm = ATX_HEADING.matcher(line);
            if (!hm.matches()) {
                body.append(line).append('\n');
                continue;
            }
            // 제목: 앞 구역을 닫는다.
            flush(units, body, currentPath, sectionSeq, sectionTitle, sectionPath);
            int level = hm.group(1).length();
            String title = hm.group(2) == null ? "" : CLOSING_HASHES.matcher(hm.group(2)).replaceAll("").strip();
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

    private static void flush(List<SourceUnit> units, StringBuilder body, String path,
                              int sectionSeq, String sectionTitle, String sectionPath) {
        String text = body.toString();
        body.setLength(0);
        if (!text.isBlank()) {
            units.add(new SourceUnit(null, path, text, sectionSeq, sectionTitle, sectionPath));
        }
    }

    private static String join(String[] stack, int depth) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < depth; i++) {
            if (stack[i] != null && !stack[i].isEmpty()) {
                parts.add(stack[i]);
            }
        }
        return parts.isEmpty() ? null : String.join(" > ", parts);
    }

    // ---- PDF ----

    static ExtractedDocument pdf(byte[] bytes) throws ExtractionException {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            if (doc.isEncrypted()) {
                throw new ExtractionException("encrypted PDF", null);
            }
            int pages = doc.getNumberOfPages();
            List<PdfSection> sections = outlineSections(doc, pages);
            if (sections.isEmpty()) {
                sections = fixedSections(pages);
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<SourceUnit> units = new ArrayList<>();
            for (int p = 1; p <= pages; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = normalizeNewlines(stripper.getText(doc));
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
        } catch (Exception e) {
            throw new ExtractionException("PDF extraction failed", e);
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
                String title = item.getTitle() == null || item.getTitle().isBlank() ? "(제목 없음)" : item.getTitle().strip();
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
