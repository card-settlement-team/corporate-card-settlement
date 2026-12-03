package com.cardsettlement.card.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import com.cardsettlement.card.dto.CardTransactionItem;
import com.cardsettlement.common.config.ClockConfig;

/**
 * card_transaction 한 행. 일시는 카드사가 보낸 시각을 한국 시각으로 바꿔 저장.
 */
public record CardTransaction(
        String cardCompanyCode,
        String approvalNo,
        String transactionType,
        long cardId,
        LocalDateTime transactedAt,
        BigDecimal totalAmount,
        BigDecimal supplyAmount,
        BigDecimal vatAmount,
        String merchantName,
        String merchantBusinessNo,
        LocalDateTime registeredAt,
        LocalDateTime receivedAt,
        String createdBy) {

    public static CardTransaction of(CardTransactionItem item, long cardId, LocalDateTime receivedAt, String createdBy) {
        return new CardTransaction(item.cardCompanyCode(), item.approvalNo(), item.transactionType(), cardId,
                toKoreaTime(item.transactedAt()), item.totalAmount(), item.supplyAmount(), item.vatAmount(),
                item.merchantName(), item.merchantBusinessNo(), toKoreaTime(item.registeredAt()), receivedAt, createdBy);
    }

    // DB TIMESTAMP는 시간대가 없음. 같은 순간을 한국 시각으로 맞춰 넣어야 귀속월이 어긋나지 않음
    private static LocalDateTime toKoreaTime(OffsetDateTime value) {
        return value.atZoneSameInstant(ClockConfig.ZONE).toLocalDateTime();
    }
}
