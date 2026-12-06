-- 兼容此前创建视频后尚未写回 video_id 的批次明细；后续由启动恢复按视频状态收尾。
UPDATE video_import_item i
JOIN video v ON v.user_id = i.user_id AND v.bvid = i.bvid
SET i.video_id = v.id
WHERE i.status = 'RUNNING' AND i.video_id IS NULL;
