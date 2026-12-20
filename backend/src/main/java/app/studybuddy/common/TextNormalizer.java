package app.studybuddy.common;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 문자열 비교 전 정규화 (R12, R33). */
public final class TextNormalizer {

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern ALL_WHITESPACE = Pattern.compile("\\s", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern PUNCTUATION = Pattern.compile("\\p{P}");

    private TextNormalizer() {
    }

    /** R12: NFKC, 연속 공백 문자를 공백 하나로, 앞뒤 공백 제거. 근거 quote 검증·족보 중복 판정에 쓴다. */
    public static String citation(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC);
        return WHITESPACE_RUN.matcher(n).replaceAll(" ").strip();
    }

    /** R33: NFKC → 소문자 → 모든 공백 제거 → 유니코드 문장부호 제거. 단답 채점·문제 중복 판정에 쓴다. */
    public static String answer(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(java.util.Locale.ROOT);
        n = ALL_WHITESPACE.matcher(n).replaceAll("");
        return PUNCTUATION.matcher(n).replaceAll("");
    }

    public static int length(String s) {
        return s == null ? 0 : s.codePointCount(0, s.length());
    }
}
