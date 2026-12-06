package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.service.RagDependencyProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {
    @Mock private SessionMapper sessionMapper;
    @Mock private MessageMapper messageMapper;
    @Mock private RagDependencyProvider dependencies;
    @Mock private ChatQuotaManager quotaManager;
    @InjectMocks private ChatServiceImpl service;

    @Test
    void missingSessionRejectsBeforeTakingQuotaOrPersisting() {
        assertThatThrownBy(() -> service.streamMessage(10L, "问题", 7L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(3001);

        verifyNoInteractions(quotaManager, messageMapper, dependencies);
    }

    @Test
    void anotherUsersSessionRejectsBeforeTakingQuotaOrPersisting() {
        Session session = new Session();
        session.setId(10L);
        session.setUserId(8L);
        when(sessionMapper.selectById(10L)).thenReturn(session);

        assertThatThrownBy(() -> service.streamMessage(10L, "问题", 7L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(3001);

        verifyNoInteractions(quotaManager, messageMapper, dependencies);
    }
}
