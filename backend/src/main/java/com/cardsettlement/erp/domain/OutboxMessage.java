package com.cardsettlement.erp.domain;

import java.time.LocalDateTime;

/**
 * outbox_message 한 행(전송 본문 제외). 전송 현황 화면용.
 */
public record OutboxMessage(
        long outboxMessageId,
        long journalEntryId,
        String entryNo,
        String sendStatus,
        int retryCount,
        LocalDateTime nextRetryAt,
        LocalDateTime sentAt,
        String lastErrorMessage) {

    public static final String PENDING = "PENDING";
    public static final String SENT = "SENT";
    public static final String RETRY_WAIT = "RETRY_WAIT";
}
