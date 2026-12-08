package com.cardsettlement.transfer.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;

public record TransferDetailResponse(
        String transferNo,
        String cardCompanyCode,
        String cardCompanyName,
        String billingMonth,
        BigDecimal amount,
        String depositBankCode,
        String depositAccountNo,
        String status,
        int inquiryCount,
        OffsetDateTime lastInquiryAt,
        OffsetDateTime nextInquiryAt,
        OffsetDateTime requestedAt,
        OffsetDateTime completedAt,
        String bankResultCode,
        String bankResultMessage,
        String createdBy,
        String approvedBy,
        OffsetDateTime approvedAt,
        boolean approvable,
        List<History> history) {

    public record History(String eventType, String fromStatus, String toStatus, Integer inquirySeq, Integer httpStatus,
                          String bankResultCode, String detailMessage, OffsetDateTime occurredAt) {
    }

    public static TransferDetailResponse of(PaymentTransfer transfer, List<TransferHistory> histories, String loginId) {
        TransferItemResponse item = TransferItemResponse.of(transfer, loginId);
        List<History> history = histories.stream()
                .map(h -> new History(h.eventType(), h.fromStatus(), h.toStatus(), h.inquirySeq(), h.httpStatus(),
                        h.bankResultCode(), h.detailMessage(), TransferItemResponse.toOffset(h.occurredAt())))
                .toList();
        return new TransferDetailResponse(item.transferNo(), item.cardCompanyCode(), item.cardCompanyName(),
                item.billingMonth(), item.amount(), item.depositBankCode(), item.depositAccountNo(), item.status(),
                item.inquiryCount(), item.lastInquiryAt(), item.nextInquiryAt(), item.requestedAt(),
                item.completedAt(), item.bankResultCode(), item.bankResultMessage(), item.createdBy(),
                item.approvedBy(), item.approvedAt(), item.approvable(), history);
    }
}
