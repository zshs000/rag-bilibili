package com.example.ragbilibili.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/** 检索参数与待评估的追问补全开关。 */
@Component
@Validated
@ConfigurationProperties(prefix = "rag.retrieval")
public class RetrievalProperties {
    @Min(1)
    @Max(50)
    private int topK = 5;
    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private double similarityThreshold = 0.0;
    private boolean followUpHistoryEnabled = false;
    @Min(1)
    @Max(10)
    private int historyMaxTurns = 2;
    @Min(64)
    @Max(4096)
    private int historyMaxCharacters = 512;

    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }
    public double getSimilarityThreshold() { return similarityThreshold; }
    public void setSimilarityThreshold(double similarityThreshold) { this.similarityThreshold = similarityThreshold; }
    public boolean isFollowUpHistoryEnabled() { return followUpHistoryEnabled; }
    public void setFollowUpHistoryEnabled(boolean followUpHistoryEnabled) { this.followUpHistoryEnabled = followUpHistoryEnabled; }
    public int getHistoryMaxTurns() { return historyMaxTurns; }
    public void setHistoryMaxTurns(int historyMaxTurns) { this.historyMaxTurns = historyMaxTurns; }
    public int getHistoryMaxCharacters() { return historyMaxCharacters; }
    public void setHistoryMaxCharacters(int historyMaxCharacters) { this.historyMaxCharacters = historyMaxCharacters; }
}
