package com.example.ragbilibili.util;

/**
 * 向量ID生成工具类
 *
 * 兼容旧向量 ID，新导入在末尾追加本次导入标识。
 * 示例：1001_BV1DCfsBKExV_2
 */
public class VectorIDGenerator {
    /**
     * 生成向量ID
     *
     * @param userId 用户ID
     * @param bvid BV号
     * @param chunkIndex 分片序号
     * @return 向量ID
     */
    public static String generate(Long userId, String bvid, Integer chunkIndex) {
        return String.format("%d_%s_%d", userId, bvid, chunkIndex);
    }

    public static String generate(Long userId, String bvid, Integer chunkIndex, String attemptId) {
        return generate(userId, bvid, chunkIndex) + "_" + attemptId;
    }

    /**
     * 解析向量ID
     *
     * @param vectorId 向量ID
     * @return [user_id, bvid, chunk_index]
     */
    public static String[] parse(String vectorId) {
        String[] parts = vectorId.split("_", 4);
        return parts.length > 3 ? java.util.Arrays.copyOf(parts, 3) : parts;
    }
}
