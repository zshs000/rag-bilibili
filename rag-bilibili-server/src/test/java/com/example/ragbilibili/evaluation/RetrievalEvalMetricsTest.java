package com.example.ragbilibili.evaluation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RetrievalEvalMetricsTest {
    @Test
    void scoresRankingAndMissingEvidenceSeparatelyFromNoAnswerCases() {
        var metrics = RetrievalEvalMetrics.score(List.of(
                new RetrievalEvalMetrics.Judgement(List.of("a", "b"), List.of("noise", "a", "a")),
                new RetrievalEvalMetrics.Judgement(List.of("c"), List.of()),
                new RetrievalEvalMetrics.Judgement(List.of(), List.of()),
                new RetrievalEvalMetrics.Judgement(List.of(), List.of("noise"))));

        assertThat(metrics.cases()).isEqualTo(4);
        assertThat(metrics.answerableCases()).isEqualTo(2);
        assertThat(metrics.noAnswerCases()).isEqualTo(2);
        assertThat(metrics.recallAtK()).isEqualTo(0.25);
        assertThat(metrics.meanReciprocalRank()).isEqualTo(0.25);
        assertThat(metrics.noAnswerEmptyRate()).isEqualTo(0.5);
    }

    @Test
    void reportsMissingGroupsAsNullRatherThanInventingPerfectScores() {
        var metrics = RetrievalEvalMetrics.score(List.of());

        assertThat(metrics.recallAtK()).isNull();
        assertThat(metrics.meanReciprocalRank()).isNull();
        assertThat(metrics.noAnswerEmptyRate()).isNull();
    }
}
