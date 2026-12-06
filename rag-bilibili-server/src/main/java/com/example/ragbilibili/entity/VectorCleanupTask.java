package com.example.ragbilibili.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class VectorCleanupTask {
    private Long id;
    private Long userId;
    private Long videoId;
    private String attemptId;
    private String vectorId;
    private String state;
    private Boolean uncertainWrite;
    private LocalDateTime confirmedDeleteTime;
    private Integer retryCount;
    private LocalDateTime nextAttemptTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String lastError;
}
