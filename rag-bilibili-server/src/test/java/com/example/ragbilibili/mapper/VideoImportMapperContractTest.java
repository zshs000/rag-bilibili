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
}
