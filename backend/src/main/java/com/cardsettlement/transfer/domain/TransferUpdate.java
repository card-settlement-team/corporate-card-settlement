package com.cardsettlement.transfer.domain;

import java.time.LocalDateTime;

/**
 * 이체 상태 변경 한 건. 읽은 상태·재조회 횟수가 그대로일 때만 반영(조건부 UPDATE).
 */
public record TransferUpdate(
        long paymentTransferId,
        String fromStatus,
        int fromInquiryCount,
        String toStatus,
        int inquiryCount,
        LocalDateTime nextInquiryAt,
        LocalDateTime lastInquiryAt,
        LocalDateTime requestedAt,
        LocalDateTime completedAt,
        String bankTransactionNo,
        String bankResultCode,
        String bankResultMessage,
        String updatedBy) {
}
