package com.example.ragbilibili.transformer;

import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleCue;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitlePage;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleTrack;
import com.example.ragbilibili.config.SubtitleChunkingProperties;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.content.MediaContent;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubtitleCueChunkerTest {

    @Test
    void shouldBalanceChunksOnCueBoundariesAndOverlapTwoCues() {
        SubtitleChunkingProperties properties = new SubtitleChunkingProperties();
        SubtitleCueChunker chunker = new SubtitleCueChunker(properties, new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = cues(10, 70);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "中文（自动生成）", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试", List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, false);

        assertEquals(2, chunks.size());
        assertEquals(350, tokenCount(chunks.get(0).text()));
        assertEquals(490, tokenCount(chunks.get(1).text()));
        assertEquals(0L, chunks.get(0).startTimeMs());
        assertEquals(5000L, chunks.get(0).endTimeMs());
        assertEquals(3000L, chunks.get(1).startTimeMs());
        assertEquals(10000L, chunks.get(1).endTimeMs());
        assertTrue(chunks.get(1).text().startsWith("cue-3 "));
        assertFalse(chunks.get(0).text().contains("cue-5 "));
    }

    @Test
    void shouldIncreaseChunkCountWhenCueBoundariesWouldExceedMaxTokens() {
        SubtitleCueChunker chunker = new SubtitleCueChunker(
                new SubtitleChunkingProperties(), new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = List.of(
                cue(0, 290),
                cue(1, 310),
                cue(2, 300)
        );
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试", List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, false);

        assertEquals(3, chunks.size());
        assertTrue(chunks.stream().allMatch(chunk -> tokenCount(chunk.text()) <= 500));
    }

    @Test
    void shouldKeepRealTokenizerChunksWithinBudgetAndCoverEveryCue() throws IOException {
        SubtitleChunkingProperties properties = new SubtitleChunkingProperties();
        TokenCountEstimator estimator = new JTokkitTokenCountEstimator();
        SubtitleCueChunker chunker = new SubtitleCueChunker(properties, estimator);
        List<BilibiliSubtitleCue> cues = realSubtitleCues(1000);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试", List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, false);

        assertFalse(chunks.isEmpty());
        int previousEnd = 0;
        for (TimestampedSubtitleChunk chunk : chunks) {
            int start = (int) (chunk.startTimeMs() / 1000);
            int end = (int) (chunk.endTimeMs() / 1000);
            assertTrue(start <= previousEnd);
            assertTrue(previousEnd - start <= properties.getOverlapCues());
            assertTrue(end > previousEnd);
            assertEquals(String.join("\n", cues.subList(start, end).stream()
                    .map(BilibiliSubtitleCue::content).toList()), chunk.text());
            assertTrue(estimator.estimate(chunk.text()) <= properties.getMaxTokens());
            assertEquals(page.cid(), chunk.cid());
            assertEquals(page.page(), chunk.pageNumber());
            previousEnd = end;
        }
        assertEquals(cues.size(), previousEnd);
    }

    @Test
    void shouldAvoidRepeatedlyTokenizingLongRemainingTranscripts() throws IOException {
        CountingTokenEstimator estimator = new CountingTokenEstimator(new JTokkitTokenCountEstimator());
        SubtitleCueChunker chunker = new SubtitleCueChunker(new SubtitleChunkingProperties(), estimator);
        List<BilibiliSubtitleCue> cues = realSubtitleCues(3000);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试", List.of(track));
        int transcriptCharacters = String.join("\n", cues.stream()
                .map(BilibiliSubtitleCue::content).toList()).length();

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, false);

        assertFalse(chunks.isEmpty());
        assertTrue(estimator.charactersEstimated < transcriptCharacters * 8L,
                "Tokenizer processed " + estimator.charactersEstimated + " characters for a "
                        + transcriptCharacters + " character transcript");
    }

    @Test
    void shouldCountPartTitleAgainstActualChunkAndOverlapBudgets() {
        SubtitleCueChunker chunker = new SubtitleCueChunker(
                new SubtitleChunkingProperties(), new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = cues(10, 70);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        String part = "word ".repeat(50).strip();
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 2, part, List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, true);

        assertEquals(2, chunks.size());
        assertEquals(400, tokenCount(chunks.get(0).text()));
        assertEquals(470, tokenCount(chunks.get(1).text()));
        assertTrue(chunks.get(1).text().startsWith("分P标题：" + part + "\ncue-4 "));
        assertEquals(4000L, chunks.get(1).startTimeMs());
        assertEquals(10000L, chunks.get(1).endTimeMs());
    }

    @Test
    void shouldKeepPartTitlesWithinTheRealTokenizerBudget() throws IOException {
        SubtitleChunkingProperties properties = new SubtitleChunkingProperties();
        TokenCountEstimator estimator = new JTokkitTokenCountEstimator();
        SubtitleCueChunker chunker = new SubtitleCueChunker(properties, estimator);
        List<BilibiliSubtitleCue> cues = realSubtitleCues(1000);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "哈苏超清模式与二次裁切", List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, true);

        assertFalse(chunks.isEmpty());
        assertTrue(chunks.stream().allMatch(chunk -> chunk.text().startsWith("分P标题：" + page.part() + "\n")));
        assertTrue(chunks.stream().allMatch(chunk -> estimator.estimate(chunk.text()) <= properties.getMaxTokens()));
        assertEquals(0L, chunks.get(0).startTimeMs());
        assertEquals(cues.size() * 1000L, chunks.get(chunks.size() - 1).endTimeMs());
    }

    @Test
    void shouldRejectPartTitleThatLeavesNoBodyBudget() {
        SubtitleCueChunker chunker = new SubtitleCueChunker(
                new SubtitleChunkingProperties(), new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = cues(1, 10);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(
                123L, 2, "word ".repeat(500).strip(), List.of(track));

        BusinessException failure = assertThrows(BusinessException.class,
                () -> chunker.split(page, track, cues, true));

        assertEquals(ErrorCode.VIDEO_IMPORT_FAILED.getCode(), failure.getCode());
        assertEquals("第 2 P 标题需要 500 tokens，字幕切片上限为 500 tokens，未留出正文空间。", failure.getMessage());
    }

    @Test
    void shouldKeepIndivisibleLongCueWithItsPartTitle() {
        SubtitleCueChunker chunker = new SubtitleCueChunker(
                new SubtitleChunkingProperties(), new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = cues(1, 600);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 2, "说明", List.of(track));

        List<TimestampedSubtitleChunk> chunks = chunker.split(page, track, cues, true);

        assertEquals(1, chunks.size());
        assertEquals("分P标题：说明\n" + cues.get(0).content(), chunks.get(0).text());
        assertEquals(601, tokenCount(chunks.get(0).text()));
    }

    @Test
    void shouldLeaveEmptyPartTitlesAndEmptyCueListsUnchanged() {
        SubtitleCueChunker chunker = new SubtitleCueChunker(
                new SubtitleChunkingProperties(), new WordTokenEstimator());
        List<BilibiliSubtitleCue> cues = cues(1, 10);
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(1L, "ai-zh", "", false, cues);
        BilibiliSubtitlePage emptyPart = new BilibiliSubtitlePage(123L, 2, " ", List.of(track));
        BilibiliSubtitlePage longPart = new BilibiliSubtitlePage(
                123L, 2, "word ".repeat(500).strip(), List.of(track));

        assertEquals(cues.get(0).content(), chunker.split(emptyPart, track, cues, true).get(0).text());
        assertTrue(chunker.split(longPart, track, List.of(), true).isEmpty());
    }

    private List<BilibiliSubtitleCue> realSubtitleCues(int count) throws IOException {
        List<String> lines = new ArrayList<>();
        try (var input = getClass().getResourceAsStream("/retrieval-eval/cases.json")) {
            JsonNode fixture = new ObjectMapper().readTree(input);
            for (JsonNode document : fixture.path("documents")) {
                lines.addAll(Arrays.asList(document.path("text").asText().split("\n")));
            }
        }
        List<BilibiliSubtitleCue> cues = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            cues.add(new BilibiliSubtitleCue(BigDecimal.valueOf(index), BigDecimal.valueOf(index + 1L),
                    (long) index, 2, lines.get(index % lines.size())));
        }
        return cues;
    }

    private List<BilibiliSubtitleCue> cues(int count, int tokensPerCue) {
        List<BilibiliSubtitleCue> cues = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            cues.add(cue(index, tokensPerCue));
        }
        return cues;
    }

    private BilibiliSubtitleCue cue(int index, int tokenCount) {
        String text = "cue-" + index + " " + "word ".repeat(tokenCount - 1).trim();
        return new BilibiliSubtitleCue(
                BigDecimal.valueOf(index),
                BigDecimal.valueOf(index + 1L),
                (long) index,
                2,
                text
        );
    }

    private int tokenCount(String text) {
        return new WordTokenEstimator().estimate(text);
    }

    private static final class CountingTokenEstimator implements TokenCountEstimator {
        private final TokenCountEstimator delegate;
        private long charactersEstimated;

        private CountingTokenEstimator(TokenCountEstimator delegate) {
            this.delegate = delegate;
        }

        @Override
        public int estimate(String text) {
            charactersEstimated += text.length();
            return delegate.estimate(text);
        }

        @Override
        public int estimate(MediaContent content) {
            return delegate.estimate(content);
        }

        @Override
        public int estimate(Iterable<MediaContent> contents) {
            return delegate.estimate(contents);
        }
    }

    private static final class WordTokenEstimator implements TokenCountEstimator {
        @Override
        public int estimate(String text) {
            return text.isBlank() ? 0 : text.trim().split("\\s+").length;
        }

        @Override
        public int estimate(org.springframework.ai.content.MediaContent content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int estimate(Iterable<org.springframework.ai.content.MediaContent> contents) {
            throw new UnsupportedOperationException();
        }
    }
}
