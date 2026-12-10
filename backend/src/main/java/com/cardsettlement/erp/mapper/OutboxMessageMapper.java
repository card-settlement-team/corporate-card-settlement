package com.cardsettlement.erp.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.erp.domain.DueOutboxMessage;
import com.cardsettlement.erp.domain.OutboxMessage;

@Mapper
public interface OutboxMessageMapper {

    int insertMessage(@Param("journalEntryId") long journalEntryId,
                      @Param("entryNo") String entryNo,
                      @Param("payload") String payload,
                      @Param("createdBy") String createdBy);

    List<Long> selectDueIds(@Param("now") LocalDateTime now, @Param("limit") int limit);

    List<DueOutboxMessage> lockByIds(@Param("outboxMessageIds") List<Long> outboxMessageIds);

    int lease(@Param("outboxMessageId") long outboxMessageId,
              @Param("leaseUntil") LocalDateTime leaseUntil,
              @Param("now") LocalDateTime now,
              @Param("updatedBy") String updatedBy);

    int release(@Param("outboxMessageId") long outboxMessageId,
                @Param("leaseUntil") LocalDateTime leaseUntil,
                @Param("now") LocalDateTime now,
                @Param("updatedBy") String updatedBy);

    int markSent(@Param("outboxMessageId") long outboxMessageId,
                 @Param("sentAt") LocalDateTime sentAt,
                 @Param("updatedBy") String updatedBy);

    int markRetryWait(@Param("outboxMessageId") long outboxMessageId,
                      @Param("retryCount") int retryCount,
                      @Param("nextRetryAt") LocalDateTime nextRetryAt,
                      @Param("lastErrorMessage") String lastErrorMessage,
                      @Param("updatedBy") String updatedBy);

    long countMessages(@Param("sendStatus") String sendStatus);

    List<OutboxMessage> selectMessages(@Param("sendStatus") String sendStatus,
                                       @Param("offset") int offset,
                                       @Param("size") int size);
}
