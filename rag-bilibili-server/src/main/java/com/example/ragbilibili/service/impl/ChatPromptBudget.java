package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.enums.MessageRole;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 为当前问题、检索上下文和完整历史轮次分配 token 预算。 */
@Component
public class ChatPromptBudget {
    private static final int MAX_CONTENT_CHARACTERS = 8000;
    private static final int TOKENS_PER_MESSAGE = 4;
    private static final int ASSISTANT_PRIMING_TOKENS = 3;

    private final ChatProperties properties;
    private final TokenCountEstimator tokenCountEstimator;

    @Autowired
    public ChatPromptBudget(ChatProperties properties) {
        this(properties, new JTokkitTokenCountEstimator());
    }

    ChatPromptBudget(ChatProperties properties, TokenCountEstimator tokenCountEstimator) {
        this.properties = properties;
        this.tokenCountEstimator = tokenCountEstimator;
    }

    public void validateInput(String content) {
        if (content == null || content.isBlank()) {
            throw invalidInput("消息内容不能为空");
        }
        if (content.length() > MAX_CONTENT_CHARACTERS) {
            throw invalidInput("消息内容最多8000字符");
        }
        if (tokenCountEstimator.estimate(content) > properties.getMaxInputTokens()) {
            throw invalidInput("消息内容超过输入 token 上限（" + properties.getMaxInputTokens() + "）");
        }
    }

    public List<org.springframework.ai.chat.messages.Message> selectHistory(
            String systemPrompt, String current, List<Message> history) {
        long inputBudget = (long) properties.getPromptTokens() - properties.getReservedOutputTokens();
        long usedTokens = estimatedPromptTokens(systemPrompt, current, List.of());
        if (usedTokens > inputBudget) {
            throw invalidInput("当前问题与检索内容超过对话长度上限");
        }

        List<Turn> turns = completeTurns(history);
        int firstSelected = turns.size();
        for (int index = turns.size() - 1; index >= 0; index--) {
            Turn turn = turns.get(index);
            long turnTokens = messageTokens(turn.user()) + messageTokens(turn.assistant());
            if (turnTokens > inputBudget - usedTokens) {
                break;
            }
            usedTokens += turnTokens;
            firstSelected = index;
        }

        List<org.springframework.ai.chat.messages.Message> selected = new ArrayList<>();
        for (int index = firstSelected; index < turns.size(); index++) {
            Turn turn = turns.get(index);
            selected.add(new UserMessage(turn.user()));
            selected.add(new AssistantMessage(turn.assistant()));
        }
        return List.copyOf(selected);
    }

    /** 输入消息的估算量，包含每条消息格式和 assistant 起始开销，不包含输出预留。 */
    public long estimatedPromptTokens(String systemPrompt, String current,
                                      List<org.springframework.ai.chat.messages.Message> history) {
        long tokens = ASSISTANT_PRIMING_TOKENS + messageTokens(systemPrompt) + messageTokens(current);
        for (org.springframework.ai.chat.messages.Message message : history) {
            tokens += messageTokens(message.getText());
        }
        return tokens;
    }

    private List<Turn> completeTurns(List<Message> history) {
        List<Message> ordered = history.stream().sorted(Comparator.comparing(Message::getId)).toList();
        List<Turn> turns = new ArrayList<>();
        Message pendingUser = null;
        for (Message message : ordered) {
            if (MessageRole.USER.getCode().equals(message.getRole())) {
                pendingUser = message;
            } else {
                if (MessageRole.ASSISTANT.getCode().equals(message.getRole()) && pendingUser != null) {
                    turns.add(new Turn(pendingUser.getContent(), message.getContent()));
                }
                pendingUser = null;
            }
        }
        return turns;
    }

    private long messageTokens(String text) {
        return (long) tokenCountEstimator.estimate(text) + TOKENS_PER_MESSAGE;
    }

    private BusinessException invalidInput(String message) {
        return new BusinessException(ErrorCode.PARAM_ERROR.getCode(), message);
    }

    private record Turn(String user, String assistant) {
    }
}
