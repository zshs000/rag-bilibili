package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.dto.response.MessageSourceResponse;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.entity.MessageSource;
import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.MessageSourceMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.service.CitationService;
import com.example.ragbilibili.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageServiceImplTest {
    @Mock
    private MessageMapper messageMapper;
    @Mock
    private SessionMapper sessionMapper;
    @Mock
    private MessageSourceMapper messageSourceMapper;
    @Mock
    private CitationService citationService;
    @InjectMocks
    private MessageServiceImpl messageService;

    @Test
    void pageReturnsChronologicalMessagesAndOnlyLoadsSourcesForThatPage() {
        Session session = new Session();
        session.setId(5L);
        session.setUserId(7L);
        when(sessionMapper.selectById(5L)).thenReturn(session);
        when(messageMapper.selectRecentBeforeId(5L, 20L, 3))
                .thenReturn(List.of(message(19), message(18), message(17)));
        when(messageSourceMapper.selectByMessageIds(List.of(18L, 19L))).thenReturn(List.of());
        when(citationService.toResponses(List.of())).thenReturn(List.of());

        var page = messageService.pageMessages(5L, 7L, 20L, 2);

        assertEquals(List.of(18L, 19L), page.items().stream().map(item -> item.getId()).toList());
        assertTrue(page.hasMore());
        assertEquals(18L, page.nextCursor());
        verify(messageSourceMapper).selectByMessageIds(List.of(18L, 19L));
    }

    @Test
    void emptyMessagePageHasNoCursorAndDoesNotQuerySources() {
        Session session = new Session();
        session.setId(5L);
        session.setUserId(7L);
        when(sessionMapper.selectById(5L)).thenReturn(session);
        when(messageMapper.selectRecentBeforeId(5L, null, 31)).thenReturn(List.of());

        var page = messageService.pageMessages(5L, 7L, null, 30);

        assertEquals(List.of(), page.items());
        assertFalse(page.hasMore());
        assertNull(page.nextCursor());
        verifyNoInteractions(messageSourceMapper, citationService);
    }

    @Test
    void messagePageRejectsForeignSessionBeforeReadingMessages() {
        Session session = new Session();
        session.setUserId(9L);
        when(sessionMapper.selectById(5L)).thenReturn(session);

        BusinessException error = assertThrows(BusinessException.class,
                () -> messageService.pageMessages(5L, 7L, null, 30));

        assertEquals(3001, error.getCode());
        verifyNoInteractions(messageMapper, messageSourceMapper);
    }

    private Message message(long id) {
        Message message = new Message();
        message.setId(id);
        message.setSessionId(5L);
        message.setRole("USER");
        message.setContent("问题" + id);
        message.setCreateTime(LocalDateTime.of(2026, 12, 6, 10, 0));
        return message;
    }

    @Test
    void shouldReturnPersistedSourcesWhenReloadingHistory() {
        Session session = new Session();
        session.setId(5L);
        session.setUserId(7L);
        Message message = new Message();
        message.setId(11L);
        message.setSessionId(5L);
        message.setRole("ASSISTANT");
        message.setContent("回答[1]");
        message.setCreateTime(LocalDateTime.of(2026, 8, 15, 1, 0));
        MessageSource source = new MessageSource();
        source.setMessageId(11L);
        source.setCitationIndex(1);
        MessageSourceResponse response = new MessageSourceResponse();
        response.setIndex(1);

        when(sessionMapper.selectById(5L)).thenReturn(session);
        when(messageMapper.selectBySessionId(5L)).thenReturn(List.of(message));
        when(messageSourceMapper.selectByMessageIds(List.of(11L))).thenReturn(List.of(source));
        when(citationService.toResponses(List.of(source))).thenReturn(List.of(response));

        var messages = messageService.listMessages(5L, 7L);

        assertEquals(1, messages.size());
        assertEquals(1, messages.get(0).getSources().get(0).getIndex());
    }
}
