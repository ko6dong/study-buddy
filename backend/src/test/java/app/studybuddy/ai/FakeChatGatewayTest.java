package app.studybuddy.ai;

import java.util.List;

import app.studybuddy.document.ChunkRow;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static app.studybuddy.support.Chunks.chunk;
import static org.assertj.core.api.Assertions.assertThat;

class FakeChatGatewayTest {

    private final FakeChatGateway fake = new FakeChatGateway();
    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode call(ModelRequest r) {
        return json.readTree(fake.call(r));
    }

    @Test
    void r17_summaryUsesFirstSentencesDeterministically() {
        List<ChunkRow> chunks = List.of(chunk(1, "짧다. 다음 문장."), chunk(2, "교착상태는 순환 대기로 생긴다. 둘째."),
                chunk(3, "셋째 청크의 첫 문장이다."), chunk(4, "넷째 청크 문장입니다."));
        JsonNode one = call(PromptBuilder.summary(new Tasks.SummaryTask("s", "ONE_PAGE", chunks, 3, 0)));
        assertThat(one.get("statements")).hasSize(1);
        assertThat(one.get("statements").get(0).get("text").stringValue()).isEqualTo("교착상태는 순환 대기로 생긴다.");
        JsonNode detailed = call(PromptBuilder.summary(new Tasks.SummaryTask("s", "DETAILED", chunks, 15, 0)));
        assertThat(detailed.get("statements")).hasSize(3);
        assertThat(fake.call(PromptBuilder.summary(new Tasks.SummaryTask("s", "DETAILED", chunks, 15, 0))))
                .isEqualTo(fake.call(PromptBuilder.summary(new Tasks.SummaryTask("s", "DETAILED", chunks, 15, 0))));
    }

    @Test
    void r17_cheatsheetOnlyDefinitions() {
        JsonNode out = call(PromptBuilder.cheatsheet(new Tasks.CheatsheetTask(List.of(
                chunk(1, "교착상태는 서로 기다리는 상태다."), chunk(2, "기아는 계속 밀리는 문제다."),
                chunk(3, "에이징은 우선순위를 올린다."), chunk(4, "넷째는 쓰지 않는다.")), 0)));
        assertThat(out.get("definitions")).hasSize(3);
        assertThat(out.get("definitions").get(0).get("term").stringValue()).isEqualTo("교착상태는");
        assertThat(out.get("formulas")).isEmpty();
        assertThat(out.get("pitfalls")).isEmpty();
    }

    @Test
    void r17_quizCandidates() {
        ChunkRow c = chunk(7, "순환 대기는 프로세스들이 원형으로 서로의 자원을 기다리는 조건이다. 둘째 문장.");
        JsonNode out = call(PromptBuilder.quiz(new Tasks.QuizTask(List.of(c),
                List.of("SHORT_ANSWER", "MULTIPLE_CHOICE", "ESSAY"), "NORMAL", null, 0)));
        JsonNode sa = out.get("questions").get(0);
        assertThat(sa.get("answer").stringValue()).isEqualTo("프로세스들이");
        assertThat(sa.get("stem").stringValue()).isEqualTo("빈칸에 들어갈 말은? 순환 대기는 ____ 원형으로 서로의 자원을 기다리는 조건이다.");
        JsonNode mc = out.get("questions").get(1);
        assertThat(mc.get("options")).hasSize(4);
        assertThat(mc.get("options").get(0).stringValue()).isEqualTo("프로세스들이");
        assertThat(mc.get("correctIndex").intValue()).isZero();
        JsonNode essay = out.get("questions").get(2);
        assertThat(essay.get("stem").stringValue()).startsWith("다음 내용을 설명하시오: 순환 대기는");
        assertThat(essay.get("rubric").get(0).get("points").intValue()).isEqualTo(6);
        assertThat(essay.get("citations").get(0).get("chunkId").longValue()).isEqualTo(7);
    }

    @Test
    void ac49_verifierNormalizesAnswer() {
        ChunkRow c = chunk(1, "교착상태는 순환 대기가 있을 때 생긴다.");
        JsonNode ok = call(PromptBuilder.verify(new Tasks.VerifyTask("SHORT_ANSWER", "?", null, null, "순환대기", List.of(c))));
        assertThat(ok.get("verdict").stringValue()).isEqualTo("SUPPORTED");
        JsonNode no = call(PromptBuilder.verify(new Tasks.VerifyTask("SHORT_ANSWER", "?", null, null, "기아", List.of(c))));
        assertThat(no.get("verdict").stringValue()).isEqualTo("NOT_SUPPORTED");
    }

    @Test
    void ac60_essayGradingRatio() {
        // 모범답안 2자 이상 어절 10개 중 6개 포함 → [round(3.6)=4, round(2.4)=2]
        String model = "가가 나나 다다 라라 마마 바바 사사 아아 자자 차차";
        String answer = "가가 나나 다다 라라 마마 바바";
        JsonNode out = call(PromptBuilder.grade(new Tasks.GradeTask("문제",
                List.of(new Tasks.RubricItem("내용 정확성", 6), new Tasks.RubricItem("핵심어 포함", 4)), model, answer, List.of())));
        assertThat(out.get("criteria").get(0).get("score").intValue()).isEqualTo(4);
        assertThat(out.get("criteria").get(1).get("score").intValue()).isEqualTo(2);
    }

    @Test
    void r17_distractorsNeedThreeDistinctWords() {
        assertThat(FakeChatGateway.distractors("교착상태 순환", "교착상태")).hasSize(1);
        assertThat(FakeChatGateway.longestWord("a 가나다라, 가나다라마!")).isEqualTo("가나다라마");
    }
}
