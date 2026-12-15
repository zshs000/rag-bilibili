package com.example.ragbilibili.transformer;

import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleCue;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitlePage;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleTrack;
import com.example.ragbilibili.config.SubtitleChunkingProperties;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

@Component
public class SubtitleCueChunker {
    private final SubtitleChunkingProperties properties;
    private final TokenCountEstimator tokenCountEstimator;

    @Autowired
    public SubtitleCueChunker(SubtitleChunkingProperties properties) {
        this(properties, new JTokkitTokenCountEstimator());
    }

    SubtitleCueChunker(SubtitleChunkingProperties properties, TokenCountEstimator tokenCountEstimator) {
        this.properties = properties;
        this.tokenCountEstimator = tokenCountEstimator;
    }

    public List<TimestampedSubtitleChunk> split(BilibiliSubtitlePage page,
                                                BilibiliSubtitleTrack track,
                                                List<BilibiliSubtitleCue> cues,
                                                boolean includePart) {
        if (cues.isEmpty()) {
            return List.of();
        }

        int targetTokens = requirePositive(properties.getTargetTokens(), "targetTokens");
        int minTokens = requirePositive(properties.getMinTokens(), "minTokens");
        int maxTokens = requirePositive(properties.getMaxTokens(), "maxTokens");
        int overlapCues = Math.max(0, properties.getOverlapCues());
        String partPrefix = includePart && !page.part().isBlank()
                ? "分P标题：" + page.part().strip() + "\n" : "";
        int partTokens = tokenCountEstimator.estimate(partPrefix);
        if (partTokens >= maxTokens) {
            throw new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED.getCode(),
                    "第 " + page.page() + " P 标题需要 " + partTokens + " tokens，字幕切片上限为 "
                            + maxTokens + " tokens，未留出正文空间。");
        }
        int maxBodyTokens = maxTokens - partTokens;
        int minBodyTokens = Math.max(1, minTokens - partTokens);
        int targetBodyTokens = Math.max(1, targetTokens - partTokens);
        int totalTokens = estimate(cues, 0, cues.size(), "");
        int minimumChunkCount = divideRoundingUp(totalTokens, maxBodyTokens);
        int maximumChunkCount = Math.max(1, totalTokens / minBodyTokens);
        int idealChunkCount = Math.max(1, Math.round((float) totalTokens / targetBodyTokens));
        int chunkCount = Math.max(minimumChunkCount, Math.min(idealChunkCount, maximumChunkCount));

        int[] cueTokenPrefix = new int[cues.size() + 1];
        for (int index = 0; index < cues.size(); index++) {
            cueTokenPrefix[index + 1] = cueTokenPrefix[index]
                    + tokenCountEstimator.estimate(cues.get(index).content());
        }
        int newlineTokens = tokenCountEstimator.estimate("\n");
        List<Integer> boundaries = partition(cues, cueTokenPrefix, newlineTokens, chunkCount, maxBodyTokens);
        while (exceedsMaxTokens(cues, boundaries, maxTokens, partPrefix) && chunkCount < cues.size()) {
            boundaries = partition(cues, cueTokenPrefix, newlineTokens, ++chunkCount, maxBodyTokens);
        }
        List<TimestampedSubtitleChunk> chunks = new ArrayList<>(boundaries.size());
        int uniqueStart = 0;
        for (int uniqueEnd : boundaries) {
            int chunkStart = overlapStart(cues, uniqueStart, uniqueEnd, overlapCues, maxTokens, partPrefix);
            List<BilibiliSubtitleCue> chunkCues = cues.subList(chunkStart, uniqueEnd);
            chunks.add(new TimestampedSubtitleChunk(
                    page.cid(),
                    page.page(),
                    track.language(),
                    toMilliseconds(chunkCues.get(0).from()),
                    toMilliseconds(chunkCues.get(chunkCues.size() - 1).to()),
                    partPrefix + joinContent(chunkCues)
            ));
            uniqueStart = uniqueEnd;
        }
        return List.copyOf(chunks);
    }

    private List<Integer> partition(List<BilibiliSubtitleCue> cues,
                                    int[] cueTokenPrefix,
                                    int newlineTokens,
                                    int requestedChunkCount,
                                    int maxBodyTokens) {
        int chunkCount = Math.min(requestedChunkCount, cues.size());
        List<Integer> boundaries = new ArrayList<>(chunkCount);
        int start = 0;

        for (int chunkIndex = 0; chunkIndex < chunkCount - 1; chunkIndex++) {
            int chunksRemaining = chunkCount - chunkIndex;
            int remainingTokens = estimateRange(cueTokenPrefix, newlineTokens, start, cues.size());
            int desiredTokens = Math.max(1, Math.round((float) remainingTokens / chunksRemaining));
            int lastAllowedEnd = cues.size() - (chunksRemaining - 1);
            int bestEnd = start + 1;
            int bestDistance = Integer.MAX_VALUE;

            for (int end = start + 1; end <= lastAllowedEnd; end++) {
                int tokens = estimateRange(cueTokenPrefix, newlineTokens, start, end);
                if (tokens > maxBodyTokens && end > start + 1) {
                    break;
                }
                int distance = Math.abs(tokens - desiredTokens);
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    bestEnd = end;
                }
            }
            boundaries.add(bestEnd);
            start = bestEnd;
        }
        boundaries.add(cues.size());
        return boundaries;
    }

    // 前缀和用于候选搜索；BPE 的段间 token 数不可直接相加，上限与 overlap 仍按实际文本校验。
    private int estimateRange(int[] cueTokenPrefix, int newlineTokens, int start, int end) {
        return cueTokenPrefix[end] - cueTokenPrefix[start] + (end - start - 1) * newlineTokens;
    }

    private int overlapStart(List<BilibiliSubtitleCue> cues,
                             int uniqueStart,
                             int uniqueEnd,
                             int overlapCues,
                             int maxTokens,
                             String partPrefix) {
        int chunkStart = uniqueStart;
        for (int count = 0; count < overlapCues && chunkStart > 0; count++) {
            int candidate = chunkStart - 1;
            if (estimate(cues, candidate, uniqueEnd, partPrefix) > maxTokens) {
                break;
            }
            chunkStart = candidate;
        }
        return chunkStart;
    }

    private boolean exceedsMaxTokens(List<BilibiliSubtitleCue> cues,
                                     List<Integer> boundaries,
                                     int maxTokens,
                                     String partPrefix) {
        int start = 0;
        for (int end : boundaries) {
            if (estimate(cues, start, end, partPrefix) > maxTokens && end > start + 1) {
                return true;
            }
            start = end;
        }
        return false;
    }

    private int estimate(List<BilibiliSubtitleCue> cues, int start, int end, String partPrefix) {
        return tokenCountEstimator.estimate(partPrefix + joinContent(cues.subList(start, end)));
    }

    private String joinContent(List<BilibiliSubtitleCue> cues) {
        return String.join("\n", cues.stream().map(BilibiliSubtitleCue::content).toList());
    }

    private long toMilliseconds(BigDecimal seconds) {
        if (seconds == null) {
            return 0L;
        }
        return seconds.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    private int divideRoundingUp(int dividend, int divisor) {
        return Math.max(1, (dividend + divisor - 1) / divisor);
    }

    private int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }
}
