package app.studybuddy.eval;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Stream;

import app.studybuddy.StudyBuddyApplication;
import app.studybuddy.config.StudyBuddyProperties;
import app.studybuddy.document.ChunkRepository;
import app.studybuddy.document.DocumentService;
import app.studybuddy.embedding.EmbeddingService;
import app.studybuddy.embedding.ModelFiles;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 검색 평가 (명세 8절 Q2). 기본 테스트에서는 빠지고 {@code ./mvnw -B test -Peval} 로만 돈다.
 * <p>
 * {@code eval/corpus/} 의 자료를 실제 경로(업로드 → 추출 → 청크 → e5 임베딩 → pgvector)로 등록하고,
 * {@code eval/retrieval.jsonl} 의 질문마다 점수 하한 없이 상위 10개를 받아 hit@k·MRR, 임계값별
 * 답 있는 질문의 재현율과 답 없는 질문의 거부율을 계산해 {@code eval/results.md} 에 쓴다.
 * 모델 캐시(~/.study-buddy/models 또는 STUDY_BUDDY_MODEL_DIR)가 있어야 하며 내려받지 않는다.
 */
@Tag("eval")
@SpringBootTest(classes = StudyBuddyApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "study-buddy.ai.mode=fake",
                "study-buddy.embedding.provider=onnx",
                "study-buddy.embedding.allow-download=false",
                "logging.level.app.studybuddy=WARN"
        })
class RetrievalEvalTest {

    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    static {
        DB.start();
    }

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DB::getJdbcUrl);
        r.add("spring.datasource.username", DB::getUsername);
        r.add("spring.datasource.password", DB::getPassword);
    }

    /** 상위 몇 개를 받아 볼지 (MRR@10). */
    static final int DEPTH = 10;
    /** 재현율 판정: 기대 청크가 이 순위 안에 있고 점수가 임계값 이상이어야 한다. */
    static final int RECALL_K = 3;
    static final double SWEEP_FROM = 0.78;
    static final double SWEEP_TO = 0.90;
    /** 평가 전 기본값 (비교용). */
    static final double PREVIOUS_DEFAULT = 0.80;

    @Autowired
    DocumentService documents;
    @Autowired
    ChunkRepository chunks;
    @Autowired
    EmbeddingService embeddings;
    @Autowired
    StudyBuddyProperties props;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    record Question(String id, String split, String q, boolean answerable, String doc, String heading, String kind) {
    }

    record Hit(String doc, String heading, double score) {
    }

    /** 한 질문의 결과: 상위 점수들과 기대 청크의 순위(1부터, 없으면 0)·점수. */
    record Outcome(Question question, List<Hit> hits, int rank, double expectedScore) {
        double top1() {
            return hits.isEmpty() ? -1 : hits.get(0).score();
        }

        boolean recalled(double t) {
            return rank >= 1 && rank <= RECALL_K && expectedScore >= t;
        }

        boolean accepted(double t) {
            return top1() >= t;
        }

        /** 1위가 나머지(2~10위 평균)보다 얼마나 두드러지는지. */
        double lift() {
            if (hits.size() < 2) {
                return 0;
            }
            return top1() - hits.subList(1, hits.size()).stream().mapToDouble(Hit::score).average().orElse(0);
        }

        /** 실험 규칙: 1위 ≥ hi 이거나, 1위 ≥ lo 이고 lift ≥ g 이면 수락. 수락하면 lo 이상을 돌려준다고 본다. */
        boolean acceptedRule(MarginRule m) {
            return top1() >= m.hi() || (top1() >= m.lo() && lift() >= m.gap());
        }

        boolean recalledRule(MarginRule m) {
            return acceptedRule(m) && rank >= 1 && rank <= RECALL_K && expectedScore >= m.lo();
        }
    }

    record MarginRule(double hi, double lo, double gap) {
    }

    @Test
    void evaluate() throws Exception {
        Path evalDir = Path.of(System.getProperty("eval.dir", "../eval")).toAbsolutePath().normalize();
        assertThat(evalDir.resolve("retrieval.jsonl")).as("eval dir: " + evalDir).exists();

        int chunkCount = ingest(evalDir.resolve("corpus"));
        List<Question> questions = load(evalDir.resolve("retrieval.jsonl"));
        List<Outcome> outcomes = new ArrayList<>();
        for (Question q : questions) {
            outcomes.add(run(q));
        }

        String report = report(outcomes, chunkCount);
        Files.writeString(evalDir.resolve("results.md"), report, StandardCharsets.UTF_8);
        System.out.println(report);

        // 평가셋 자체가 깨지지 않았는지만 확인한다 (기대 청크가 실제로 있는지). 점수 기준은 두지 않는다.
        for (Question q : questions) {
            if (q.answerable()) {
                Long n = jdbc.queryForObject("SELECT count(*) FROM document_chunk c JOIN document d ON d.id = c.document_id"
                        + " WHERE d.title = ? AND (c.heading_path = ? OR c.heading_path LIKE ?)", Long.class,
                        q.doc(), q.heading(), "% > " + q.heading());
                assertThat(n).as("expected chunk exists: " + q.id()).isPositive();
            }
        }
    }

    // ---- 실행 ----

    private int ingest(Path corpus) throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(corpus)) {
            files = s.filter(Files::isRegularFile).sorted().toList();
        }
        int total = 0;
        for (Path f : files) {
            long id = documents.upload(f.getFileName().toString(), null, Files.readAllBytes(f)).id();
            long deadline = System.nanoTime() + Duration.ofMinutes(5).toNanos();
            while (true) {
                var d = documents.get(id);
                if (d.status().equals("READY")) {
                    total += d.chunkCount();
                    break;
                }
                if (d.status().equals("FAILED") || System.nanoTime() > deadline) {
                    throw new IllegalStateException("ingest failed: " + f + " " + d);
                }
                Thread.sleep(100);
            }
        }
        return total;
    }

    private static List<Question> load(Path jsonl) throws IOException {
        ObjectMapper json = JsonMapper.builder().build();
        List<Question> out = new ArrayList<>();
        for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n = json.readTree(line);
            out.add(new Question(n.path("id").asString(), n.path("split").asString(), n.path("q").asString(),
                    n.path("answerable").asBoolean(), text(n, "doc"), text(n, "heading"), text(n, "kind")));
        }
        return out;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }

    private Outcome run(Question q) {
        float[] vec = embeddings.embedQuery(q.q().strip());
        // 점수 하한 없이 받아 임계값은 나중에 적용한다 (SearchService.raw 와 같은 SQL).
        List<ChunkRepository.Scored> res = chunks.search(vec, null, DEPTH, -2.0);
        List<Hit> hits = res.stream()
                .map(s -> new Hit(s.chunk().documentTitle(), s.chunk().headingPath(), s.score())).toList();
        int rank = 0;
        double expectedScore = -1;
        if (q.answerable()) {
            for (int i = 0; i < hits.size(); i++) {
                Hit h = hits.get(i);
                if (h.doc().equals(q.doc()) && h.heading() != null
                        && (h.heading().equals(q.heading()) || h.heading().endsWith(" > " + q.heading()))) {
                    rank = i + 1;
                    expectedScore = h.score();
                    break;
                }
            }
        }
        return new Outcome(q, hits, rank, expectedScore);
    }

    // ---- 지표 ----

    static double rate(List<Outcome> xs, Predicate<Outcome> p) {
        return xs.isEmpty() ? Double.NaN : xs.stream().filter(p).count() / (double) xs.size();
    }

    static double mrr(List<Outcome> xs) {
        return xs.stream().mapToDouble(o -> o.rank() == 0 ? 0 : 1.0 / o.rank()).average().orElse(Double.NaN);
    }

    static List<Double> thresholds() {
        List<Double> ts = new ArrayList<>();
        for (int i = 0; SWEEP_FROM + i * 0.01 <= SWEEP_TO + 1e-9; i++) {
            ts.add(Math.round((SWEEP_FROM + i * 0.01) * 100) / 100.0);
        }
        return ts;
    }

    /** 답 있는 질문 재현율과 답 없는 질문 거부율의 평균. */
    static double balanced(List<Outcome> ans, List<Outcome> unans, double t) {
        return (rate(ans, o -> o.recalled(t)) + rate(unans, o -> !o.accepted(t))) / 2;
    }

    /** train 에서 균형 점수가 가장 높은 임계값. 같으면 더 높은(더 많이 거부하는) 값. */
    static double pick(List<Outcome> ans, List<Outcome> unans) {
        double best = Double.NaN;
        double bestScore = -1;
        for (double t : thresholds()) {
            double s = balanced(ans, unans, t);
            if (s >= bestScore - 1e-12) {
                bestScore = s;
                best = t;
            }
        }
        return best;
    }

    // ---- 보고서 ----

    private String report(List<Outcome> all, int chunkCount) {
        List<Outcome> ans = all.stream().filter(o -> o.question().answerable()).toList();
        List<Outcome> unans = all.stream().filter(o -> !o.question().answerable()).toList();
        Predicate<Outcome> train = o -> o.question().split().equals("train");
        List<Outcome> ansTrain = ans.stream().filter(train).toList();
        List<Outcome> ansTest = ans.stream().filter(train.negate()).toList();
        List<Outcome> unTrain = unans.stream().filter(train).toList();
        List<Outcome> unTest = unans.stream().filter(train.negate()).toList();
        double configured = props.search().minScore();
        double picked = pick(ansTrain, unTrain);

        StringBuilder r = new StringBuilder();
        r.append("# 검색 평가 결과\n\n");
        r.append("> 생성 파일입니다. 직접 고치지 말고 `cd backend && ./mvnw -B test -Peval` 로 다시 만드세요.\n\n");
        r.append("- 날짜: ").append(LocalDate.now(ZoneId.of("Asia/Seoul"))).append('\n');
        r.append("- 임베딩 모델: `").append(ModelFiles.MODEL_ID).append("` @ `")
                .append(ModelFiles.REVISION, 0, 7).append("` (ONNX, 384차원, query:/passage: 접두어)\n");
        r.append("- 청크: 최대 ").append(props.chunk().maxChars()).append("자, 겹침 ")
                .append(props.chunk().overlapChars()).append("자 / 코퍼스 `eval/corpus/` 청크 ")
                .append(chunkCount).append("개\n");
        r.append("- 질문: 답 있음 ").append(ans.size()).append("개 (train ").append(ansTrain.size())
                .append(" / test ").append(ansTest.size()).append("), 답 없음 ").append(unans.size())
                .append("개 (train ").append(unTrain.size()).append(" / test ").append(unTest.size()).append(")\n");
        r.append("- 현재 설정 `study-buddy.search.min-score`: ").append(f2(configured)).append('\n');
        r.append("- 재현율 = 기대 청크가 상위 ").append(RECALL_K)
                .append("위 안에 있고 점수 ≥ 임계값. 거부율 = 답 없는 질문의 1위 점수 < 임계값 (검색 결과 0건 → `NOT_IN_SOURCE`).\n\n");

        r.append("## 1. 순위 (임계값 없이)\n\n");
        r.append("| 범위 | 질문 수 | hit@1 | hit@3 | MRR@10 |\n|---|---|---|---|---|\n");
        rankRow(r, "전체", ans);
        rankRow(r, "train", ansTrain);
        rankRow(r, "test", ansTest);

        r.append("\n## 2. 점수 분포\n\n");
        r.append("| 묶음 | 최소 | 25% | 중앙값 | 75% | 최대 |\n|---|---|---|---|---|---|\n");
        dist(r, "답 있음: 기대 청크 점수", ans.stream().filter(o -> o.rank() > 0).map(Outcome::expectedScore).toList());
        dist(r, "답 있음: 1위 점수", ans.stream().map(Outcome::top1).toList());
        dist(r, "답 없음(전체): 1위 점수", unans.stream().map(Outcome::top1).toList());
        dist(r, "답 없음(분야 밖): 1위 점수", unans.stream()
                .filter(o -> "out-of-domain".equals(o.question().kind())).map(Outcome::top1).toList());
        dist(r, "답 없음(같은 분야): 1위 점수", unans.stream()
                .filter(o -> "near-miss".equals(o.question().kind())).map(Outcome::top1).toList());

        r.append("\n## 3. 임계값 스윕\n\n");
        for (String[] part : new String[][] {{"전체", "all"}, {"train", "train"}, {"test (held-out)", "test"}}) {
            List<Outcome> a = part[1].equals("all") ? ans : part[1].equals("train") ? ansTrain : ansTest;
            List<Outcome> u = part[1].equals("all") ? unans : part[1].equals("train") ? unTrain : unTest;
            r.append("### ").append(part[0]).append("\n\n");
            r.append("| 임계값 | 답 있음 재현율 | 답 있음 응답률(1위 ≥ t) | 답 없음 거부율 | 오수락률 | 균형 점수 |\n")
                    .append("|---|---|---|---|---|---|\n");
            for (double t : thresholds()) {
                String mark = (Math.abs(t - PREVIOUS_DEFAULT) < 1e-9 ? " (이전 기본값)" : "")
                        + (Math.abs(t - configured) < 1e-9 ? " (현재 설정)" : "")
                        + (Math.abs(t - picked) < 1e-9 ? " (train 최적)" : "");
                r.append("| ").append(f2(t)).append(mark)
                        .append(" | ").append(pct(rate(a, o -> o.recalled(t))))
                        .append(" | ").append(pct(rate(a, o -> o.accepted(t))))
                        .append(" | ").append(pct(rate(u, o -> !o.accepted(t))))
                        .append(" | ").append(pct(rate(u, o -> o.accepted(t))))
                        .append(" | ").append(pct(balanced(a, u, t))).append(" |\n");
            }
            r.append('\n');
        }
        r.append("train 최적 임계값(균형 점수 최대, 같으면 높은 값): **").append(f2(picked)).append("**\n");

        r.append("\n## 4. 비교: 이전 기본값 vs 현재 설정 vs train 최적 vs 실험 규칙\n\n");
        java.util.LinkedHashMap<Double, String> singles = new java.util.LinkedHashMap<>();
        singles.merge(PREVIOUS_DEFAULT, "이전 기본값", (x, y) -> x + ", " + y);
        singles.merge(configured, "현재 설정", (x, y) -> x + ", " + y);
        singles.merge(picked, "train 최적", (x, y) -> x + ", " + y);
        MarginRule rule = pickRule(ansTrain, unTrain, picked);
        r.append("실험 규칙(채택 안 함, 비교용): 1위 ≥ ").append(f2(rule.hi())).append(" 이면 수락, 아니면 1위 ≥ ")
                .append(f2(rule.lo())).append(" 이고 lift(1위 − 2~10위 평균) ≥ ")
                .append(String.format(Locale.ROOT, "%.3f", rule.gap()))
                .append(" 일 때 수락. lo·gap 은 train 에서만 골랐다.\n\n");
        r.append("| 방식 | 범위 | 답 있음 재현율 | 답 없음 거부율 | 오수락 | 균형 점수 |\n|---|---|---|---|---|---|\n");
        for (String[] part : new String[][] {{"train", "train"}, {"test (held-out)", "test"}, {"전체", "all"}}) {
            List<Outcome> a = part[1].equals("all") ? ans : part[1].equals("train") ? ansTrain : ansTest;
            List<Outcome> u = part[1].equals("all") ? unans : part[1].equals("train") ? unTrain : unTest;
            singles.forEach((t, label) -> compareRow(r, "단일 임계값 " + f2(t) + " (" + label + ")", part[0], a, u,
                    o -> o.recalled(t), o -> o.accepted(t)));
            compareRow(r, "실험 규칙", part[0], a, u, o -> o.recalledRule(rule), o -> o.acceptedRule(rule));
        }

        r.append("\n## 5. 질문별 결과\n\n");
        r.append("| id | split | 질문 | 기대 순위 | 기대 점수 | 1위 점수 | lift | 1위 청크 |\n|---|---|---|---|---|---|---|---|\n");
        for (Outcome o : all) {
            Hit top = o.hits().isEmpty() ? null : o.hits().get(0);
            r.append("| ").append(o.question().id()).append(" | ").append(o.question().split())
                    .append(" | ").append(o.question().q().replace("|", "\\|"))
                    .append(" | ").append(o.question().answerable() ? (o.rank() == 0 ? ">" + DEPTH : o.rank()) : "-")
                    .append(" | ").append(o.rank() > 0 ? f3(o.expectedScore()) : "-")
                    .append(" | ").append(f3(o.top1()))
                    .append(" | ").append(f3(o.lift()))
                    .append(" | ").append(top == null ? "-" : top.doc() + " / " + top.heading())
                    .append(" |\n");
        }
        return r.toString();
    }

    /** train 에서 hi 는 고정하고 lo·gap 을 고른다. 같은 점수면 더 보수적인(gap 큰, lo 높은) 쪽. */
    static MarginRule pickRule(List<Outcome> ans, List<Outcome> unans, double hi) {
        MarginRule best = new MarginRule(hi, hi, 1.0);
        double bestScore = -1;
        for (double lo : thresholds()) {
            if (lo >= hi - 1e-9) {
                continue;
            }
            for (int gi = 0; gi <= 14; gi++) {
                MarginRule m = new MarginRule(hi, lo, 0.01 + gi * 0.005);
                double s = (rate(ans, o -> o.recalledRule(m)) + rate(unans, o -> !o.acceptedRule(m))) / 2;
                boolean better = s > bestScore + 1e-12
                        || (Math.abs(s - bestScore) < 1e-12 && (m.gap() > best.gap() + 1e-9
                        || (Math.abs(m.gap() - best.gap()) < 1e-9 && m.lo() > best.lo())));
                if (better) {
                    bestScore = s;
                    best = m;
                }
            }
        }
        return best;
    }

    private static void compareRow(StringBuilder r, String name, String scope, List<Outcome> a, List<Outcome> u,
                                   Predicate<Outcome> recalled, Predicate<Outcome> accepted) {
        double rec = rate(a, recalled);
        double rej = rate(u, accepted.negate());
        r.append("| ").append(name).append(" | ").append(scope)
                .append(" | ").append(pct(rec)).append(" (").append(a.stream().filter(recalled).count())
                .append('/').append(a.size()).append(')')
                .append(" | ").append(pct(rej))
                .append(" | ").append(u.stream().filter(accepted).count()).append('/').append(u.size())
                .append(" | ").append(pct((rec + rej) / 2)).append(" |\n");
    }

    private static void rankRow(StringBuilder r, String name, List<Outcome> xs) {
        r.append("| ").append(name).append(" | ").append(xs.size())
                .append(" | ").append(pct(rate(xs, o -> o.rank() == 1)))
                .append(" | ").append(pct(rate(xs, o -> o.rank() >= 1 && o.rank() <= 3)))
                .append(" | ").append(f3(mrr(xs))).append(" |\n");
    }

    private static void dist(StringBuilder r, String name, List<Double> xs) {
        List<Double> s = xs.stream().sorted(Comparator.naturalOrder()).toList();
        if (s.isEmpty()) {
            return;
        }
        r.append("| ").append(name).append(" | ").append(f3(s.get(0)))
                .append(" | ").append(f3(q(s, 0.25))).append(" | ").append(f3(q(s, 0.5)))
                .append(" | ").append(f3(q(s, 0.75))).append(" | ").append(f3(s.get(s.size() - 1))).append(" |\n");
    }

    private static double q(List<Double> sorted, double p) {
        double pos = p * (sorted.size() - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        return sorted.get(lo) + (sorted.get(hi) - sorted.get(lo)) * (pos - lo);
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "-" : String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    private static String f2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String f3(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
