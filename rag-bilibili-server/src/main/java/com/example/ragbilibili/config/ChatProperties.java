package com.example.ragbilibili.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@Validated
@ConfigurationProperties(prefix = "rag.chat")
public class ChatProperties {
    @Min(1)
    private int maxInputTokens = 4096;
    @Min(1)
    private int promptTokens = 12000;
    @Min(1)
    private int reservedOutputTokens = 2048;
    @Min(1)
    private int maxGlobalConcurrent = 20;
    @Min(1)
    private int maxUserConcurrent = 2;
    @Min(1)
    private int maxSessionConcurrent = 1;

    @AssertTrue(message = "promptTokens 必须大于 reservedOutputTokens")
    public boolean isPromptBudgetValid() {
        return promptTokens > reservedOutputTokens;
    }

    public int getMaxInputTokens() { return maxInputTokens; }
    public void setMaxInputTokens(int maxInputTokens) { this.maxInputTokens = maxInputTokens; }
    public int getPromptTokens() { return promptTokens; }
    public void setPromptTokens(int promptTokens) { this.promptTokens = promptTokens; }
    public int getReservedOutputTokens() { return reservedOutputTokens; }
    public void setReservedOutputTokens(int reservedOutputTokens) { this.reservedOutputTokens = reservedOutputTokens; }
    public int getMaxGlobalConcurrent() { return maxGlobalConcurrent; }
    public void setMaxGlobalConcurrent(int maxGlobalConcurrent) { this.maxGlobalConcurrent = maxGlobalConcurrent; }
    public int getMaxUserConcurrent() { return maxUserConcurrent; }
    public void setMaxUserConcurrent(int maxUserConcurrent) { this.maxUserConcurrent = maxUserConcurrent; }
    public int getMaxSessionConcurrent() { return maxSessionConcurrent; }
    public void setMaxSessionConcurrent(int maxSessionConcurrent) { this.maxSessionConcurrent = maxSessionConcurrent; }
}
