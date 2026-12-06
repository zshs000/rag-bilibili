package com.example.ragbilibili.evaluation;

import java.util.HashSet;
import java.util.List;

/** 按人工相关片段标签计分；无答案样例单独计算空召回比例。 */
final class RetrievalEvalMetrics {
    private RetrievalEvalMetrics() {
    }

    static Metrics score(List<Judgement> judgements) {
        int answerable = 0;
        int noAnswer = 0;
        int emptyNoAnswer = 0;
        double recall = 0;
        double reciprocalRank = 0;
        for (Judgement judgement : judgements) {
            if (judgement.expected().isEmpty()) {
                noAnswer++;
                if (judgement.retrieved().isEmpty()) {
                    emptyNoAnswer++;
                }
                continue;
            }
            answerable++;
            var expected = new HashSet<>(judgement.expected());
            var matching = new HashSet<>(judgement.retrieved());
            matching.retainAll(expected);
            recall += (double) matching.size() / expected.size();
            for (int rank = 0; rank < judgement.retrieved().size(); rank++) {
                if (expected.contains(judgement.retrieved().get(rank))) {
                    reciprocalRank += 1.0 / (rank + 1);
                    break;
                }
            }
        }
        return new Metrics(judgements.size(), answerable, noAnswer,
                answerable == 0 ? null : recall / answerable,
                answerable == 0 ? null : reciprocalRank / answerable,
                noAnswer == 0 ? null : (double) emptyNoAnswer / noAnswer);
    }

    record Judgement(List<String> expected, List<String> retrieved) {
    }

    record Metrics(int cases, int answerableCases, int noAnswerCases,
                   Double recallAtK, Double meanReciprocalRank, Double noAnswerEmptyRate) {
    }
}
