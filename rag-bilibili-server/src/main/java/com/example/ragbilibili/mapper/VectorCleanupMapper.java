package com.example.ragbilibili.mapper;

import com.example.ragbilibili.entity.VectorCleanupTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface VectorCleanupMapper {
    int insertImportPlans(@Param("userId") Long userId, @Param("videoId") Long videoId,
                          @Param("attemptId") String attemptId, @Param("vectorIds") List<String> vectorIds,
                          @Param("now") LocalDateTime now);

    int enqueueDeletedVectors(@Param("userId") Long userId, @Param("videoId") Long videoId,
                             @Param("vectorIds") List<String> vectorIds, @Param("now") LocalDateTime now);

    int activateImportAttempt(@Param("attemptId") String attemptId, @Param("now") LocalDateTime now,
                              @Param("firstRetryAt") LocalDateTime firstRetryAt);

    int activateAbandonedImportPlans(@Param("now") LocalDateTime now,
                                    @Param("firstRetryAt") LocalDateTime firstRetryAt);

    int deleteImportPlans(@Param("attemptId") String attemptId);

    int countImportPlans(@Param("attemptId") String attemptId, @Param("videoId") Long videoId,
                         @Param("userId") Long userId);

    List<VectorCleanupTask> selectDue(@Param("now") LocalDateTime now, @Param("limit") int limit);

    List<VectorCleanupTask> selectDueByVectorIds(@Param("vectorIds") List<String> vectorIds,
                                               @Param("now") LocalDateTime now);

    int deletePendingByIds(@Param("ids") List<Long> ids);

    int confirmFirstDeletion(@Param("ids") List<Long> ids, @Param("now") LocalDateTime now,
                             @Param("nextAttemptAt") LocalDateTime nextAttemptAt);

    int recordFailure(@Param("ids") List<Long> ids, @Param("reason") String reason,
                      @Param("nextAttemptAt") LocalDateTime nextAttemptAt);
}
