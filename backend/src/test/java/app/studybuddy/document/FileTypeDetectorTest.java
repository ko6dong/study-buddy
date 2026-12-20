package app.studybuddy.document;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import app.studybuddy.common.ApiException;
import app.studybuddy.common.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileTypeDetectorTest {

    @Test
    void ac1_pdfWithMagicIsPdf() {
        assertThat(FileTypeDetector.detect("os.pdf", "%PDF-1.7 ...".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(MediaKind.PDF);
    }

    @Test
    void ac2_pdfExtensionWithoutMagicIsRejected() {
        assertUnsupported("fake.pdf", "hello".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void ac3_docxIsRejected() {
        assertUnsupported("notes.docx", "PK...".getBytes(StandardCharsets.UTF_8));
        assertUnsupported("noextension", "abc".getBytes(StandardCharsets.UTF_8));
        assertUnsupported(".txt", "abc".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void ac4_upperCaseTxtWithBomIsPlainText() {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = "안녕하세요".getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, all, 0, 3);
        System.arraycopy(body, 0, all, 3, body.length);
        assertThat(FileTypeDetector.detect("NOTE.TXT", all)).isEqualTo(MediaKind.TEXT);
        assertThat(FileTypeDetector.detect("a.Markdown", body)).isEqualTo(MediaKind.MARKDOWN);
    }

    @Test
    void ac5_eucKrTextIsRejected() {
        byte[] eucKr = "교착상태는 순환 대기".getBytes(Charset.forName("EUC-KR"));
        assertUnsupported("old.txt", eucKr);
    }

    @Test
    void contentTypeIsIgnored_pathPartsStripped() {
        assertThat(FileTypeDetector.baseName("C:\\x\\y\\notes.md")).isEqualTo("notes.md");
        assertThat(FileTypeDetector.stem("os-ch3.pdf")).isEqualTo("os-ch3");
    }

    private static void assertUnsupported(String name, byte[] bytes) {
        assertThatThrownBy(() -> FileTypeDetector.detect(name, bytes))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE);
    }
}
