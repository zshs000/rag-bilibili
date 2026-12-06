package com.example.ragbilibili.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class RetrievalEvaluationFixtureTest {
    @Test
    void labelledEvidenceExistsAndBelongsToTheCasesVideoScope() throws Exception {
        RetrievalEvaluationTest.Fixture fixture;
        try (var input = getClass().getResourceAsStream("/retrieval-eval/cases.json")) {
            fixture = new ObjectMapper().readValue(input, RetrievalEvaluationTest.Fixture.class);
        }
        Map<String, RetrievalEvaluationTest.Snippet> snippets = fixture.documents().stream()
                .collect(Collectors.toMap(RetrievalEvaluationTest.Snippet::id, snippet -> snippet));
        assertThat(fixture.documents()).isNotEmpty();
        assertThat(fixture.cases()).extracting(RetrievalEvaluationTest.EvalCase::group)
                .contains("direct", "follow-up", "single-video", "cross-video", "topic-switch", "no-answer");
        for (var sample : fixture.cases()) {
            assertThat(snippets.keySet()).as(sample.id()).containsAll(sample.expectedIds());
            for (String expected : sample.expectedIds()) {
                if (sample.bvid() != null) {
                    assertThat(snippets.get(expected).bvid()).as(sample.id()).isEqualTo(sample.bvid());
                }
            }
        }
        for (var snippet : fixture.documents()) {
            assertThat(snippet.source()).startsWith("subtitle-cleaning-eval-lab/outputs/");
            assertThat(snippet.firstLine()).isPositive();
            assertThat(snippet.lastLine()).isGreaterThanOrEqualTo(snippet.firstLine());
            assertThat(snippet.text()).isNotBlank();
        }
    }
}
