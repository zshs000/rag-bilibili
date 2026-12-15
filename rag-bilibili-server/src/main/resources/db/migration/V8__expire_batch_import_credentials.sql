ALTER TABLE `video_import_batch`
    ADD COLUMN `credentials_expire_time` DATETIME NULL COMMENT '导入凭证到期时间'
        AFTER `credentials_ciphertext`,
    ADD KEY `idx_batch_credentials_expire` (`credentials_expire_time`);

UPDATE `video_import_batch`
SET `credentials_expire_time` = DATE_ADD(`create_time`, INTERVAL 30 MINUTE)
WHERE `credentials_ciphertext` IS NOT NULL;

UPDATE `video_import_batch`
SET `credentials_ciphertext` = NULL, `credentials_expire_time` = NULL
WHERE `credentials_expire_time` <= CURRENT_TIMESTAMP;
