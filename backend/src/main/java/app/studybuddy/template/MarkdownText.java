package app.studybuddy.template;

/** 모델·자료에서 온 문자열을 Markdown 에 넣을 때의 최소 처리. HTML 태그가 그대로 렌더링되지 않게 한다. */
public final class MarkdownText {

    private MarkdownText() {
    }

    public static String inline(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\r", " ").replace("\n", " ").replace("<", "&lt;").strip();
    }

    public static String cell(String s) {
        return inline(s).replace("|", "\\|");
    }
}
