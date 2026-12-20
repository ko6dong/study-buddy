package app.studybuddy.quiz;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateParserTest {

    private static final Set<QuestionType> ALL = EnumSet.allOf(QuestionType.class);
    private final JsonMapper json = JsonMapper.builder().build();

    private Optional<Candidate> parse(String s) {
        JsonNode n = json.readTree(s);
        return CandidateParser.parse(n, ALL);
    }

    private static final String CITE = "\"explanation\":\"해설\",\"citations\":[{\"chunkId\":1,\"quote\":\"교착상태는 순환\"}]";

    @Test
    void ac46_structureFailures() {
        // 보기 3개
        assertThat(parse("{\"type\":\"MULTIPLE_CHOICE\",\"stem\":\"q\",\"options\":[\"a\",\"b\",\"c\"],\"correctIndex\":0," + CITE + "}")).isEmpty();
        // 정규화 후 같은 보기
        assertThat(parse("{\"type\":\"MULTIPLE_CHOICE\",\"stem\":\"q\",\"options\":[\"순환 대기\",\"순환대기.\",\"c\",\"d\"],\"correctIndex\":0," + CITE + "}")).isEmpty();
        // correctIndex 4
        assertThat(parse("{\"type\":\"MULTIPLE_CHOICE\",\"stem\":\"q\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctIndex\":4," + CITE + "}")).isEmpty();
        // 서술형 기준 합계 9
        assertThat(parse("{\"type\":\"ESSAY\",\"stem\":\"q\",\"modelAnswer\":\"m\",\"rubric\":[{\"criterion\":\"a\",\"points\":5},{\"criterion\":\"b\",\"points\":4}]," + CITE + "}")).isEmpty();
        // 근거 없음
        assertThat(parse("{\"type\":\"SHORT_ANSWER\",\"stem\":\"q\",\"answer\":\"a\",\"explanation\":\"e\",\"citations\":[]}")).isEmpty();
        // 단답 31자
        assertThat(parse("{\"type\":\"SHORT_ANSWER\",\"stem\":\"q\",\"answer\":\"" + "가".repeat(31) + "\"," + CITE + "}")).isEmpty();
    }

    @Test
    void r26_validCandidates() {
        assertThat(parse("{\"type\":\"MULTIPLE_CHOICE\",\"stem\":\"q\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctIndex\":3," + CITE + "}")).isPresent();
        assertThat(parse("{\"type\":\"SHORT_ANSWER\",\"stem\":\"q\",\"answer\":\"순환 대기\",\"acceptedAnswers\":null," + CITE + "}")).isPresent();
        assertThat(parse("{\"type\":\"ESSAY\",\"stem\":\"q\",\"modelAnswer\":\"m\",\"rubric\":[{\"criterion\":\"a\",\"points\":6},{\"criterion\":\"b\",\"points\":4}]," + CITE + "}")).isPresent();
    }

    @Test
    void r26_typeNotRequestedIsStructureFailure() {
        JsonNode n = json.readTree("{\"type\":\"ESSAY\",\"stem\":\"q\",\"modelAnswer\":\"m\",\"rubric\":[{\"criterion\":\"a\",\"points\":6},{\"criterion\":\"b\",\"points\":4}]," + CITE + "}");
        assertThat(CandidateParser.parse(n, EnumSet.of(QuestionType.SHORT_ANSWER))).isEmpty();
    }
}
