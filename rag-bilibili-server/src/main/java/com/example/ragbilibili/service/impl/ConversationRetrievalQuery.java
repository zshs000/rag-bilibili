package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.enums.MessageRole;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** 只为带指代词的追问补入有限的用户问题，避免把助手推断送回检索。 */
@Component
public class ConversationRetrievalQuery {
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那(?:么)?|它(?:们)?|他(?:们)?|她(?:们)?|这(?:个|些|种|款|项|段)|"
                    + "上(?:述|面)|刚才|前面|前者|后者|第[一二三四五六七八九十0-9]+个).*",
            Pattern.DOTALL);

    private final RetrievalProperties properties;

    public ConversationRetrievalQuery(RetrievalProperties properties) {
        this.properties = properties;
    }

    public String build(String current, List<Message> history) {
        if (!properties.isFollowUpHistoryEnabled() || !FOLLOW_UP.matcher(current.stripLeading()).matches()) {
            return current;
        }
        List<String> questions = completedQuestions(history);
        if (questions.isEmpty()) {
            return current;
        }
        int first = Math.max(0, questions.size() - properties.getHistoryMaxTurns());
        List<String> selected = new ArrayList<>();
        int remaining = properties.getHistoryMaxCharacters();
        for (int index = questions.size() - 1; index >= first && remaining > 0; index--) {
            String question = questions.get(index);
            int length = Math.min(question.length(), remaining);
            // 保留问题开头的主题；截断时避免切开 UTF-16 代理对。
            if (length < question.length() && length > 0 && Character.isHighSurrogate(question.charAt(length - 1))) {
                length--;
            }
            selected.add(0, question.substring(0, length));
            remaining -= length + 1;
        }
        return "历史问题：" + String.join("\n", selected) + "\n当前追问：" + current;
    }

    private List<String> completedQuestions(List<Message> history) {
        List<String> questions = new ArrayList<>();
        Message pending = null;
        for (Message message : history.stream().sorted(Comparator.comparing(Message::getId)).toList()) {
            if (MessageRole.USER.getCode().equals(message.getRole())) {
                pending = message;
            } else {
                if (MessageRole.ASSISTANT.getCode().equals(message.getRole()) && pending != null) {
                    questions.add(pending.getContent());
                }
                pending = null;
            }
        }
        return questions;
    }
}
