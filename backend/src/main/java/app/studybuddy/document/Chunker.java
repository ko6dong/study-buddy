package app.studybuddy.document;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

import app.studybuddy.common.Sentences;

/**
 * 청크 분할 (R6).
 * <ul>
 *   <li>출처 단위(PDF 페이지, Markdown 구역, TXT 전체)를 넘지 않는다.</li>
 *   <li>빈 줄(문단) 경계 → 문장 경계 → 글자 수 순서로 자른다. 짧은 문단은 한 청크에 모은다.</li>
 *   <li>같은 단위의 연속 청크는 앞 청크의 끝 {@code overlap}자를 다음 청크 앞에 붙인다.
 *       본문은 {@code maxChars - overlap - 1}자 이하라 청크 전체가 {@code maxChars}자를 넘지 않는다.</li>
 *   <li>토크나이저 기준 {@code maxTokens} 를 넘는 청크는 본문을 반으로 더 나눈다.</li>
 * </ul>
 * 글자 수는 유니코드 코드 포인트 기준이다.
 */
public final class Chunker {

    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n[ \\t\\x0B\\f]*\\n");
    private static final String OVERLAP_SEPARATOR = "\n";

    private final int maxChars;
    private final int overlap;
    private final int maxBody;
    private final int maxTokens;
    private final ToIntFunction<String> tokenCounter;

    public Chunker(int maxChars, int overlap, int maxTokens, ToIntFunction<String> tokenCounter) {
        if (overlap < 0 || maxChars <= overlap + 1) {
            throw new IllegalArgumentException("maxChars must be greater than overlap + 1");
        }
        this.maxChars = maxChars;
        this.overlap = overlap;
        this.maxBody = overlap == 0 ? maxChars : maxChars - overlap - OVERLAP_SEPARATOR.length();
        this.maxTokens = maxTokens;
        this.tokenCounter = tokenCounter;
    }

    public List<ChunkDraft> chunk(List<SourceUnit> units) {
        return chunk(units, () -> {
        });
    }

    /** checkpoint 는 단위·청크마다 불린다. 취소·시간 초과면 예외를 던져 멈추게 한다. */
    public List<ChunkDraft> chunk(List<SourceUnit> units, Runnable checkpoint) {
        List<ChunkDraft> out = new ArrayList<>();
        for (SourceUnit unit : units) {
            checkpoint.run();
            List<String> contents = chunkUnit(unit.text(), checkpoint);
            for (String c : contents) {
                out.add(new ChunkDraft(out.size(), unit.page(), unit.headingPath(), c, cp(c),
                        unit.sectionSeq(), unit.sectionTitle(), unit.sectionPath()));
            }
        }
        return out;
    }

    /** 한 단위의 청크 본문 목록 (겹침 포함). */
    List<String> chunkUnit(String text) {
        return chunkUnit(text, () -> {
        });
    }

    List<String> chunkUnit(String text, Runnable checkpoint) {
        Deque<String> bodies = new ArrayDeque<>(packBodies(text));
        List<String> out = new ArrayList<>();
        while (!bodies.isEmpty()) {
            checkpoint.run();
            String body = bodies.pollFirst();
            String content = out.isEmpty() || overlap == 0
                    ? body
                    : tail(out.get(out.size() - 1), overlap) + OVERLAP_SEPARATOR + body;
            if (cp(body) > 1 && tokenCounter.applyAsInt(content) > maxTokens) {
                // 잘림으로 정보가 버려지지 않게 본문을 반으로 나눈다.
                int half = body.offsetByCodePoints(0, cp(body) / 2);
                String second = body.substring(half).strip();
                String first = body.substring(0, half).strip();
                if (!second.isEmpty()) {
                    bodies.addFirst(second);
                }
                if (!first.isEmpty()) {
                    bodies.addFirst(first);
                }
                continue;
            }
            out.add(content);
        }
        return out;
    }

    /** 문단·문장·글자 경계로 maxBody 이하 조각을 만든 뒤 이웃 조각을 maxBody 안에서 합친다. */
    List<String> packBodies(String text) {
        List<String> pieces = new ArrayList<>();
        for (String para : PARAGRAPH_BREAK.split(text)) {
            String p = para.strip();
            if (p.isEmpty()) {
                continue;
            }
            if (cp(p) <= maxBody) {
                pieces.add(p);
                continue;
            }
            // 문단이 길면 문장 경계로
            for (String sentence : Sentences.splitKeepingDelimiters(p)) {
                String s = sentence.strip();
                if (s.isEmpty()) {
                    continue;
                }
                if (cp(s) <= maxBody) {
                    pieces.add(s);
                } else {
                    pieces.addAll(hardSplit(s, maxBody));
                }
            }
        }
        List<String> bodies = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String piece : pieces) {
            if (cur.isEmpty()) {
                cur.append(piece);
            } else if (cp(cur) + 1 + cp(piece) <= maxBody) {
                cur.append('\n').append(piece);
            } else {
                bodies.add(cur.toString());
                cur.setLength(0);
                cur.append(piece);
            }
        }
        if (!cur.isEmpty()) {
            bodies.add(cur.toString());
        }
        return bodies;
    }

    static List<String> hardSplit(String s, int max) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int remaining = s.codePointCount(i, s.length());
            int end = remaining <= max ? s.length() : s.offsetByCodePoints(i, max);
            String part = s.substring(i, end).strip();
            if (!part.isEmpty()) {
                out.add(part);
            }
            i = end;
        }
        return out;
    }

    static String tail(String s, int n) {
        int len = cp(s);
        if (len <= n) {
            return s;
        }
        return s.substring(s.offsetByCodePoints(0, len - n));
    }

    static int cp(CharSequence s) {
        return Character.codePointCount(s, 0, s.length());
    }

    public int maxChars() {
        return maxChars;
    }
}
