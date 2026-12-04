package com.cardsettlement.ledger.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 원 승인의 전표는 있는데 반대 분개가 아직 없는 카드 취소.
 */
public record PendingCancel(
        long cancelTransactionId,
        String approvalNo,
        LocalDateTime canceledAt,
        BigDecimal cancelAmount,
        long approvalTransactionId,
        BigDecimal approvalAmount,
        long originalEntryId,
        String originalEntryNo,
        long sourceClaimId) {
}
