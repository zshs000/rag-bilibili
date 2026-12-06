package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.entity.Message;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationRetrievalQueryTest {
    private final RetrievalProperties properties = new RetrievalProperties();
    private final ConversationRetrievalQuery query = new ConversationRetrievalQuery(properties);

    @Test
    void keepsCurrentQueryByDefaultUntilRealRetrievalEvaluationSupportsEnablingHistory() {
        assertThat(query.build("它的主摄有什么特点？", phoneHistory())).isEqualTo("它的主摄有什么特点？");
    }

    @Test
    void fillsAnExplicitFollowUpWithUserTopicWithoutReusingAssistantClaims() {
        properties.setFollowUpHistoryEnabled(true);

        assertThat(query.build("它的主摄有什么特点？", phoneHistory()))
                .isEqualTo("历史问题：OPPO Find X9s Pro 的影像怎么样？\n当前追问：它的主摄有什么特点？")
                .doesNotContain("虚构的助手结论");
    }

    @Test
    void leavesAnIndependentQuestionUnchangedAfterTopicSwitch() {
        properties.setFollowUpHistoryEnabled(true);

        assertThat(query.build("广东农家乐推荐去哪里吃？", phoneHistory()))
                .isEqualTo("广东农家乐推荐去哪里吃？");
    }

    @Test
    void ignoresIncompleteFailedTurnsAndKeepsTheMostRecentCompletedQuestion() {
        properties.setFollowUpHistoryEnabled(true);
        List<Message> history = List.of(message(1, "USER", "失败的问题"),
                message(2, "USER", "粤菜有哪些特点？"), message(3, "ASSISTANT", "回答"),
                message(4, "USER", "尚未回答的问题"));

        assertThat(query.build("那推荐去哪吃？", history))
                .isEqualTo("历史问题：粤菜有哪些特点？\n当前追问：那推荐去哪吃？");
    }

    @Test
    void boundsHistoryAndRetainsOnlyConfiguredRecentTurns() {
        properties.setFollowUpHistoryEnabled(true);
        properties.setHistoryMaxTurns(1);
        properties.setHistoryMaxCharacters(64);
        List<Message> history = List.of(message(1, "USER", "旧主题"), message(2, "ASSISTANT", "旧回答"),
                message(3, "USER", "手机".repeat(100)), message(4, "ASSISTANT", "新回答"));

        assertThat(query.build("它怎么样？", history))
                .isEqualTo("历史问题：" + "手机".repeat(32) + "\n当前追问：它怎么样？")
                .doesNotContain("旧主题");
    }

    @Test
    void noCompletedHistoryLeavesFollowUpUnchanged() {
        properties.setFollowUpHistoryEnabled(true);

        assertThat(query.build("它怎么样？", List.of())).isEqualTo("它怎么样？");
    }

    private List<Message> phoneHistory() {
        return List.of(message(2, "ASSISTANT", "虚构的助手结论"),
                message(1, "USER", "OPPO Find X9s Pro 的影像怎么样？"));
    }

    private static Message message(long id, String role, String content) {
        Message message = new Message();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }
}
