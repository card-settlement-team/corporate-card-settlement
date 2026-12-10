package com.cardsettlement.erp.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.erp.domain.OutboxMessage;

public record ErpOutboxListResponse(int page, int size, long totalCount, List<Item> items) {

    public record Item(
            String entryNo,
            String sendStatus,
            int retryCount,
            OffsetDateTime sentAt,
            String lastErrorMessage,
            long journalEntryId,
            OffsetDateTime nextRetryAt) {

        // PENDING의 next_retry_at은 전송 선점 기한이라 다음 재시도 시각으로 보여 주지 않음
        public static Item of(OutboxMessage message) {
            LocalDateTime nextRetryAt = OutboxMessage.RETRY_WAIT.equals(message.sendStatus()) ? message.nextRetryAt() : null;
            return new Item(message.entryNo(), message.sendStatus(), message.retryCount(), toOffset(message.sentAt()),
                    message.lastErrorMessage(), message.journalEntryId(), toOffset(nextRetryAt));
        }

        private static OffsetDateTime toOffset(LocalDateTime value) {
            return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
        }
    }
}
