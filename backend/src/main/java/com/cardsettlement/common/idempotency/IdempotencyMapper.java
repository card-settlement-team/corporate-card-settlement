package com.cardsettlement.common.idempotency;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface IdempotencyMapper {

    int insertInProgress(IdempotencyRecord record);

    IdempotencyRecord selectByKey(@Param("memberId") long memberId, @Param("idempotencyKey") String idempotencyKey);

    int updateTakeOver(@Param("recordId") long recordId,
                       @Param("previousStartedAt") LocalDateTime previousStartedAt,
                       @Param("startedAt") LocalDateTime startedAt,
                       @Param("loginId") String loginId);

    int updateCompleted(@Param("recordId") long recordId,
                        @Param("startedAt") LocalDateTime startedAt,
                        @Param("responseStatus") int responseStatus,
                        @Param("responseBody") String responseBody,
                        @Param("completedAt") LocalDateTime completedAt,
                        @Param("loginId") String loginId);

    int deleteInProgress(@Param("recordId") long recordId, @Param("startedAt") LocalDateTime startedAt);
}
