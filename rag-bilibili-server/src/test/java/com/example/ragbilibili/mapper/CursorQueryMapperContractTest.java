package com.example.ragbilibili.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CursorQueryMapperContractTest {
    @Test
    void recentHistoryIsSessionScopedAndBoundedBeforeCurrentMessage() throws Exception {
        String sql = sql("MessageMapper", "selectRecentBeforeId",
                Map.of("sessionId", 5L, "beforeId", 20L, "limit", 10));

        assertTrue(sql.contains("WHERE session_id = ?"));
        assertTrue(sql.contains("AND id < ?"));
        assertTrue(sql.contains("ORDER BY id DESC LIMIT ?"));
    }

    @Test
    void firstMessagePageOmitsCursorButRetainsLimit() throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("sessionId", 5L);
        parameters.put("beforeId", null);
        parameters.put("limit", 31);

        String sql = sql("MessageMapper", "selectRecentBeforeId", parameters);

        assertFalse(sql.contains("id <"));
        assertTrue(sql.endsWith("ORDER BY id DESC LIMIT ?"));
    }

    @Test
    void videoPageScopesOwnerCursorStatusAndTreatsSearchAsLiteralSubstring() throws Exception {
        String sql = sql("VideoMapper", "selectPageByUserId",
                Map.of("userId", 7L, "beforeId", 20L, "limit", 31, "query", "%", "status", "SUCCESS"));

        assertTrue(sql.contains("WHERE user_id = ? AND id < ?"));
        assertTrue(sql.contains("LOCATE(?, title) > 0 OR LOCATE(?, bvid) > 0"));
        assertTrue(sql.contains("AND status = ? ORDER BY id DESC LIMIT ?"));
    }

    @Test
    void sessionSearchUsesDisplayTitleIncludingAllVideoSessions() throws Exception {
        String sql = sql("SessionMapper", "selectPageWithVideoTitleByUserId",
                Map.of("userId", 7L, "beforeId", 20L, "limit", 31, "query", "全部视频"));

        assertTrue(sql.contains("WHERE s.user_id = ? AND s.id < ?"));
        assertTrue(sql.contains("COALESCE(v.title, '全部视频知识库')"));
        assertTrue(sql.endsWith("ORDER BY s.id DESC LIMIT ?"));
    }

    private String sql(String mapper, String method, Map<String, Object> parameters) throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/" + mapper + ".xml";
        try (var stream = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration.getMappedStatement("com.example.ragbilibili.mapper." + mapper + "." + method)
                .getBoundSql(parameters).getSql().replaceAll("\\s+", " ").trim();
    }
}
