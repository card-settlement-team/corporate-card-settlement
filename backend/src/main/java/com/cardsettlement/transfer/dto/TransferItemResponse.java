package com.cardsettlement.transfer.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.transfer.domain.PaymentTransfer;

public record TransferItemResponse(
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
        boolean approvable) {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    /**
     * approvable은 로그인 사용자 기준. 승인 대기이고 등록자가 아닐 때만 true.
     */
    public static TransferItemResponse of(PaymentTransfer transfer, String loginId) {
        return new TransferItemResponse(transfer.transferNo(), transfer.cardCompanyCode(), transfer.cardCompanyName(),
                toMonth(transfer.billingMonth()), transfer.transferAmount(), transfer.depositBankCode(),
                transfer.depositAccountNo(), transfer.transferStatus(), transfer.inquiryCount(),
                toOffset(transfer.lastInquiryAt()), toOffset(transfer.nextInquiryAt()),
                toOffset(transfer.requestedAt()), toOffset(transfer.completedAt()), transfer.bankResultCode(),
                transfer.bankResultMessage(), transfer.createdBy(), transfer.approvedBy(),
                toOffset(transfer.approvedAt()), transfer.isApprovableBy(loginId));
    }

    static String toMonth(String yyyymm) {
        return YearMonth.parse(yyyymm, MONTH).toString();
    }

    static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ClockConfig.ZONE).toOffsetDateTime();
    }
}
