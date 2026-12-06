package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.enums.MessageRole;
import com.example.ragbilibili.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.MediaContent;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatPromptBudgetTest {
    @Test
    void rejectsMissingOrBlankInput() {
        ChatPromptBudget budget = budget(4096, 12000, 2048);

        for (String content : Arrays.asList(null, "", " ", "\n\t")) {
            assertThatThrownBy(() -> budget.validateInput(content))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("消息内容不能为空")
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void acceptsEightThousandCharactersAndRejectsOneMore() {
        ChatPromptBudget budget = budget(9000, 20000, 2048);

        assertThatCode(() -> budget.validateInput("字".repeat(8000))).doesNotThrowAnyException();
        assertThatThrownBy(() -> budget.validateInput("字".repeat(8001)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("消息内容最多8000字符")
                .extracting("code").isEqualTo(400);
    }

    @Test
    void acceptsInputAtTokenLimitAndRejectsOneMoreToken() {
        ChatPromptBudget budget = budget(4, 100, 10);

        assertThatCode(() -> budget.validateInput("abcd")).doesNotThrowAnyException();
        assertThatThrownBy(() -> budget.validateInput("abcde"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("消息内容超过输入 token 上限（4）")
                .extracting("code").isEqualTo(400);
    }

    @Test
    void reservesOutputAndCountsSystemContextCurrentQuestionAndMessageFormatting() {
        ChatPromptBudget exact = budget(4096, 29, 10);
        ChatPromptBudget tooSmall = budget(4096, 28, 10);

        assertThat(exact.estimatedPromptTokens("context", "q", List.of())).isEqualTo(19);
        assertThat(exact.selectHistory("context", "q", List.of())).isEmpty();
        assertThatThrownBy(() -> tooSmall.selectHistory("context", "q", List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前问题与检索内容超过对话长度上限")
                .extracting("code").isEqualTo(400);
    }

    @Test
    void keepsMostRecentCompleteTurnsWithinRemainingBudget() {
        ChatPromptBudget budget = budget(4096, 47, 10);
        List<Message> history = List.of(
                user(1, "u1"), assistant(2, "a1"),
                user(3, "u2"), assistant(4, "a2"),
                user(5, "u3"), assistant(6, "a3"));

        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory("s", "q", history);

        assertThat(selected).extracting(org.springframework.ai.chat.messages.Message::getText)
                .containsExactly("u2", "a2", "u3", "a3");
        assertThat(selected.get(0)).isInstanceOf(UserMessage.class);
        assertThat(selected.get(1)).isInstanceOf(AssistantMessage.class);
        assertThat(budget.estimatedPromptTokens("s", "q", selected) + 10).isEqualTo(47);
    }

    @Test
    void sortsHistoricalMessagesByIdBeforePairingAndReturnsChronologicalOrder() {
        ChatPromptBudget budget = budget(4096, 100, 10);
        List<Message> history = List.of(assistant(4, "a2"), assistant(2, "a1"), user(3, "u2"), user(1, "u1"));

        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory("s", "q", history);

        assertThat(selected).extracting(org.springframework.ai.chat.messages.Message::getText)
                .containsExactly("u1", "a1", "u2", "a2");
        assertThat(history).extracting(Message::getId).containsExactly(4L, 2L, 3L, 1L);
    }

    @Test
    void dropsUnansweredUsersAndAssistantMessagesWithoutAdjacentUser() {
        ChatPromptBudget budget = budget(4096, 500, 10);
        List<Message> history = List.of(
                assistant(1, "孤立回答"),
                user(2, "失败后遗留的问题"),
                user(3, "有效问题"),
                assistant(4, "有效回答"),
                assistant(5, "重复回答"),
                user(6, "尚未回答的问题"));

        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory("s", "q", history);

        assertThat(selected).extracting(org.springframework.ai.chat.messages.Message::getText)
                .containsExactly("有效问题", "有效回答");
    }

    @Test
    void doesNotSplitTurnWhenOnlyItsUserMessageFits() {
        ChatPromptBudget budget = budget(4096, 28, 10);

        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory("s", "q",
                List.of(user(1, "u"), assistant(2, "a")));

        assertThat(selected).isEmpty();
    }

    @Test
    void doesNotSkipOversizedLatestTurnToIncludeAnOlderTurn() {
        ChatPromptBudget budget = budget(4096, 40, 10);
        List<Message> history = List.of(
                user(1, "u"), assistant(2, "a"),
                user(3, "long-question"), assistant(4, "long-answer"));

        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory("s", "q", history);

        assertThat(selected).isEmpty();
    }

    @Test
    void productionTokenizerSupportsChineseConversationWithinDefaultBudget() {
        ChatPromptBudget budget = new ChatPromptBudget(properties(4096, 12000, 2048));
        String system = "请根据字幕回答：视频解释了向量检索。";
        String current = "向量检索有什么作用？";

        assertThatCode(() -> budget.validateInput(current)).doesNotThrowAnyException();
        List<org.springframework.ai.chat.messages.Message> selected = budget.selectHistory(system, current,
                List.of(user(1, "这个视频介绍什么？"), assistant(2, "介绍检索增强生成。")));

        assertThat(selected).hasSize(2);
        assertThat(budget.estimatedPromptTokens(system, current, selected) + 2048).isLessThanOrEqualTo(12000);
    }

    private static ChatPromptBudget budget(int maxInputTokens, int promptTokens, int reservedOutputTokens) {
        return new ChatPromptBudget(properties(maxInputTokens, promptTokens, reservedOutputTokens),
                new CharacterTokenEstimator());
    }

    private static ChatProperties properties(int maxInputTokens, int promptTokens, int reservedOutputTokens) {
        ChatProperties properties = mock(ChatProperties.class);
        when(properties.getMaxInputTokens()).thenReturn(maxInputTokens);
        when(properties.getPromptTokens()).thenReturn(promptTokens);
        when(properties.getReservedOutputTokens()).thenReturn(reservedOutputTokens);
        return properties;
    }

    private static Message user(long id, String content) {
        return message(id, MessageRole.USER, content);
    }

    private static Message assistant(long id, String content) {
        return message(id, MessageRole.ASSISTANT, content);
    }

    private static Message message(long id, MessageRole role, String content) {
        Message message = new Message();
        message.setId(id);
        message.setRole(role.getCode());
        message.setContent(content);
        return message;
    }

    private static final class CharacterTokenEstimator implements TokenCountEstimator {
        @Override
        public int estimate(String text) {
            return text.length();
        }

        @Override
        public int estimate(MediaContent content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int estimate(Iterable<MediaContent> contents) {
            throw new UnsupportedOperationException();
        }
    }
}
