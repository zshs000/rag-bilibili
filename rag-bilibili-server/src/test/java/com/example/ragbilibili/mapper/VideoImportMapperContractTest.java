package com.example.ragbilibili.mapper;

import com.example.ragbilibili.entity.Video;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VideoImportMapperContractTest {

    @Test
    void migrationDefinesBatchAndItemTables() throws IOException {
        String sql = Files.readString(Path.of(
                "src/main/resources/db/migration/V4__add_video_import_batch.sql"));

        assertThat(sql).contains("CREATE TABLE IF NOT EXISTS `video_import_batch`");
        assertThat(sql).contains("CREATE TABLE IF NOT EXISTS `video_import_item`");
        assertThat(sql).contains("`credentials_ciphertext` TEXT");
        assertThat(sql).contains("KEY `idx_batch_user_created` (`user_id`, `create_time`)");
        assertThat(sql).contains("KEY `idx_item_status_id` (`status`, `id`)");
        assertThat(sql).contains("`active_bvid` VARCHAR(50) GENERATED ALWAYS AS");
        assertThat(sql).contains("UNIQUE KEY `uk_item_user_active_bvid` (`user_id`, `active_bvid`)");
    }

    @Test
    void mapperSqlEnforcesOwnershipAndConditionalClaiming() throws IOException {
        String batchXml = Files.readString(Path.of(
                "src/main/resources/mapper/VideoImportBatchMapper.xml"));
        String itemXml = Files.readString(Path.of(
                "src/main/resources/mapper/VideoImportItemMapper.xml"));

        assertThat(batchXml).contains("WHERE id = #{id} AND user_id = #{userId}");
        assertThat(batchXml).contains("WHERE user_id = #{userId}");
        assertThat(batchXml).contains("LIMIT 20");
        assertThat(itemXml).contains("WHERE id = #{id} AND status = 'QUEUED'");
        assertThat(itemXml).contains("status IN ('QUEUED', 'RUNNING')");
        assertThat(itemXml).contains("LEFT JOIN video_import_item active_item");
        assertThat(itemXml).contains("WHERE failed_item.batch_id = #{batchId} AND failed_item.status = 'FAILED'");
        assertThat(itemXml).contains("AND active_item.id IS NULL");
        assertThat(itemXml).contains("SET status = 'QUEUED', start_time = NULL");
        assertThat(itemXml).contains("INSERT IGNORE INTO video_import_item");
    }

    @Test
    void queuedSelectionRotatesUsersAndKeepsOldestItemFirst() throws IOException {
        Configuration configuration = new Configuration();
        String resource = "mapper/VideoImportItemMapper.xml";
        try (var stream = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }
        var sql = configuration.getMappedStatement(VideoImportItemMapper.class.getName() + ".selectNextQueued")
                .getBoundSql(Map.of("lastUserId", 7L));

        assertThat(sql.getSql().replaceAll("\\s+", " "))
                .contains("WHERE status = 'QUEUED' ORDER BY CASE WHEN user_id > ? THEN 0 ELSE 1 END, user_id, id LIMIT 1");
        assertThat(sql.getParameterMappings()).extracting(ParameterMapping::getProperty)
                .containsExactly("lastUserId");
    }

    @Test
    void videoUpdatePersistsImportTimeChangedByRetry() throws IOException {
        Configuration configuration = new Configuration();
        String resource = "mapper/VideoMapper.xml";
        try (var stream = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }

        var sql = configuration.getMappedStatement(VideoMapper.class.getName() + ".update")
                .getBoundSql(new Video());

        assertThat(sql.getSql().replaceAll("\\s+", " ")).contains("import_time = ?");
        assertThat(sql.getParameterMappings()).extracting(ParameterMapping::getProperty)
                .contains("importTime");
    }

    @Test
    void credentialCleanupAppliesToEveryStatusAndRetryLocksBatch() throws IOException {
        Configuration configuration = new Configuration();
        String resource = "mapper/VideoImportBatchMapper.xml";
        try (var stream = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }
        String prefix = VideoImportBatchMapper.class.getName() + ".";
        String clear = configuration.getMappedStatement(prefix + "clearCredentials")
                .getBoundSql(Map.of("id", 10L)).getSql().replaceAll("\\s+", " ");
        assertThat(clear).contains("credentials_ciphertext = NULL", "credentials_expire_time = NULL", "WHERE id = ?")
                .doesNotContain("status");
        String expired = configuration.getMappedStatement(prefix + "clearExpiredCredentials")
                .getBoundSql(Map.of("now", LocalDateTime.now())).getSql().replaceAll("\\s+", " ");
        assertThat(expired).contains("credentials_expire_time <= ?").doesNotContain("status");
        String locked = configuration.getMappedStatement(prefix + "selectByIdForUpdate")
                .getBoundSql(Map.of("id", 10L)).getSql().replaceAll("\\s+", " ");
        assertThat(locked).contains("WHERE id = ? FOR UPDATE");
    }

    @Test
    void credentialMigrationExpiresOldDataUsingOriginalCreationTime() throws IOException {
        String sql = Files.readString(Path.of(
                "src/main/resources/db/migration/V8__expire_batch_import_credentials.sql"));

        assertThat(sql).contains("ADD COLUMN `credentials_expire_time` DATETIME",
                "ADD KEY `idx_batch_credentials_expire` (`credentials_expire_time`)",
                "DATE_ADD(`create_time`, INTERVAL 30 MINUTE)",
                "WHERE `credentials_expire_time` <= CURRENT_TIMESTAMP",
                "`credentials_ciphertext` = NULL");
    }
}
