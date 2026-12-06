package com.example.ragbilibili.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VectorCleanupMapperContractTest {
    private Configuration configuration;

    @BeforeEach
    void parseMapper() throws IOException {
        configuration = new Configuration();
        try (var input = getClass().getResourceAsStream("/mapper/VectorCleanupMapper.xml")) {
            assertThat(input).isNotNull();
            new XMLMapperBuilder(input, configuration, "mapper/VectorCleanupMapper.xml",
                    configuration.getSqlFragments()).parse();
        }
    }

    @Test
    void dueQueriesExcludeActivePlansAndRespectRetryTime() {
        String scheduled = sql("selectDue", Map.of("now", LocalDateTime.now(), "limit", 100));
        String targeted = sql("selectDueByVectorIds", Map.of("now", LocalDateTime.now(),
                "vectorIds", java.util.List.of("attempt-1-vector")));

        assertThat(scheduled).contains("WHERE state = 'PENDING' AND next_attempt_time <= ?")
                .contains("LIMIT ?");
        assertThat(targeted).contains("WHERE state = 'PENDING' AND next_attempt_time <= ?")
                .contains("AND vector_id IN");
    }

    @Test
    void importActivationAndCompletionStayWithinOneAttempt() {
        String activation = sql("activateImportAttempt", Map.of("attemptId", "attempt-1",
                "now", LocalDateTime.now(), "firstRetryAt", LocalDateTime.now().plusSeconds(60)));
        String completion = sql("deleteImportPlans", Map.of("attemptId", "attempt-1"));
        String count = sql("countImportPlans", Map.of("attemptId", "attempt-1", "videoId", 1L, "userId", 2L));

        assertThat(activation).contains("WHERE attempt_id = ? AND state = 'IMPORTING'");
        assertThat(completion).contains("WHERE attempt_id = ? AND state = 'IMPORTING'");
        assertThat(count).contains("attempt_id = ? AND video_id = ? AND user_id = ?")
                .contains("AND state = 'IMPORTING'");
    }

    @Test
    void recoveryDoesNotActivateAnotherImportInProgress() {
        String recovery = sql("activateAbandonedImportPlans", Map.of("now", LocalDateTime.now(),
                "firstRetryAt", LocalDateTime.now().plusSeconds(60)));

        assertThat(recovery).contains("v.id = t.video_id AND v.user_id = t.user_id")
                .contains("WHERE t.state = 'IMPORTING' AND (v.id IS NULL OR v.status = 'FAILED')");
    }

    @Test
    void ordinaryDeleteCannotOverwriteUncertainWriteConfirmation() {
        String enqueue = sql("enqueueDeletedVectors", Map.of("userId", 1L, "videoId", 2L,
                "vectorIds", java.util.List.of("existing-vector"), "now", LocalDateTime.now()));

        assertThat(enqueue).contains("INSERT IGNORE INTO vector_cleanup_task")
                .doesNotContain("ON DUPLICATE KEY UPDATE");
    }

    @Test
    void acknowledgementAndFirstConfirmationOnlyAffectSelectedPendingTasks() {
        String acknowledgement = sql("deletePendingByIds", Map.of("ids", java.util.List.of(1L)));
        String confirmation = sql("confirmFirstDeletion", Map.of("ids", java.util.List.of(1L),
                "now", LocalDateTime.now(), "nextAttemptAt", LocalDateTime.now().plusSeconds(60)));

        assertThat(acknowledgement).contains("WHERE state = 'PENDING' AND id IN");
        assertThat(confirmation).contains("WHERE state = 'PENDING' AND uncertain_write = TRUE")
                .contains("confirmed_delete_time IS NULL AND id IN");
    }

    @Test
    void migrationPersistsUniqueVectorTasksWithoutDependingOnDeletedVideoRows() throws IOException {
        String migration;
        try (var input = getClass().getResourceAsStream("/db/migration/V6__add_vector_cleanup_task.sql")) {
            assertThat(input).isNotNull();
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(migration).contains("UNIQUE KEY `uk_cleanup_vector_id` (`vector_id`)")
                .contains("`confirmed_delete_time` DATETIME NULL")
                .contains("KEY `idx_cleanup_due` (`state`, `next_attempt_time`, `id`)")
                .doesNotContain("FOREIGN KEY");
    }

    private String sql(String statementId, Map<String, Object> parameters) {
        return configuration.getMappedStatement(VectorCleanupMapper.class.getName() + "." + statementId)
                .getBoundSql(parameters).getSql().replaceAll("\\s+", " ").trim();
    }
}
