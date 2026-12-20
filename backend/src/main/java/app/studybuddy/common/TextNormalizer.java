package app.studybuddy.common;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 문자열 비교 전 정규화 (R12, R33). */
public final class TextNormalizer {

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern ALL_WHITESPACE = Pattern.compile("\\s", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern PUNCTUATION = Pattern.compile("\\p{P}");
    /** 폭 없는 문자. 프롬프트(PromptBuilder.escape)에서 떼므로 근거 비교에서도 뗀다. */
    private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B-\\u200F\\u2060-\\u2064\\uFEFF\\u00AD\\u180E]");

    private TextNormalizer() {
    }

    /** 폭 없는 문자(ZWSP·ZWNJ·ZWJ·LRM·RLM·WJ·BOM·soft hyphen 등)를 뗀다. */
    public static String stripZeroWidth(String s) {
        return ZERO_WIDTH.matcher(s).replaceAll("");
    }

    /** R12: NFKC, 폭 없는 문자 제거, 연속 공백 문자를 공백 하나로, 앞뒤 공백 제거. 근거 quote 검증·족보 중복 판정에 쓴다. */
    public static String citation(String s) {
        if (s == null) {
            return "";
        }
        String n = ZERO_WIDTH.matcher(Normalizer.normalize(s, Normalizer.Form.NFKC)).replaceAll("");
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
