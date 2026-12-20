package app.studybuddy.support;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;

/** 테스트용 PDF 생성. 한글 글꼴(맑은 고딕)이 있으면 한국어, 없으면 영어 본문을 쓴다. */
public final class TestPdfs {

    private static final File KOREAN_FONT = new File("C:/Windows/Fonts/malgun.ttf");

    private TestPdfs() {
    }

    public static boolean koreanFontAvailable() {
        return KOREAN_FONT.isFile();
    }

    /** 페이지마다 주어진 글을 쓴다. null 이면 빈 페이지(텍스트 층 없음). */
    public static byte[] pages(List<String> pageTexts) {
        return build(pageTexts, List.of());
    }

    public record Bookmark(String title, int page) {
    }

    public static byte[] build(List<String> pageTexts, List<Bookmark> bookmarks) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDFont font = koreanFontAvailable() ? PDType0Font.load(doc, KOREAN_FONT)
                    : new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pageTexts) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (text == null) {
                    continue;
                }
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 9);
                    cs.setLeading(12);
                    cs.newLineAtOffset(40, 740);
                    for (String line : wrap(text, 60)) {
                        cs.showText(line);
                        cs.newLine();
                    }
                    cs.endText();
                }
            }
            if (!bookmarks.isEmpty()) {
                PDDocumentOutline outline = new PDDocumentOutline();
                for (Bookmark b : bookmarks) {
                    PDOutlineItem item = new PDOutlineItem();
                    item.setTitle(b.title());
                    item.setDestination(doc.getPage(b.page() - 1));
                    outline.addLast(item);
                }
                doc.getDocumentCatalog().setDocumentOutline(outline);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 줄바꿈은 공백 경계에서만(단어를 자르지 않게). 문단 구분 빈 줄은 유지. */
    static List<String> wrap(String text, int width) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String para : text.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ")) {
                if (line.length() + word.length() + 1 > width && !line.isEmpty()) {
                    out.add(line.toString());
                    line.setLength(0);
                }
                if (!line.isEmpty()) {
                    line.append(' ');
                }
                line.append(word);
            }
            out.add(line.toString());
        }
        return out;
    }

    /** 문장을 반복해 대략 n 자 본문을 만든다. */
    public static String sentences(String sentence, int approxChars) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        while (sb.length() < approxChars) {
            sb.append(sentence.replace("#", String.valueOf(i++))).append(' ');
        }
        return sb.toString().strip();
    }

    public static String koOrEn(String ko, String en) {
        return koreanFontAvailable() ? ko : en;
    }
}
