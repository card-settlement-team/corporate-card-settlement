package com.cardsettlement.transfer.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * payment_transfer 한 행. 이체번호가 은행 멱등키. 계좌는 이체할 때 복사한 값이라 나중에 계좌가 바뀌어도 그대로.
 */
public record PaymentTransfer(
        long paymentTransferId,
        String transferNo,
        String cardCompanyCode,
        String cardCompanyName,
        String billingMonth,
        long cardBillId,
        long closingRunId,
        BigDecimal transferAmount,
        String withdrawBankCode,
        String withdrawAccountNo,
        String depositBankCode,
        String depositAccountNo,
        String depositHolderName,
        String transferStatus,
        int inquiryCount,
        LocalDateTime nextInquiryAt,
        LocalDateTime lastInquiryAt,
        LocalDateTime requestedAt,
        LocalDateTime completedAt,
        String bankTransactionNo,
        String bankResultCode,
        String bankResultMessage,
        String createdBy,
        String approvedBy,
        LocalDateTime approvedAt) {

    public static final String PENDING = "PENDING";
    public static final String REQUESTED = "REQUESTED";
    public static final String PROCESSING = "PROCESSING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    public static final String MANUAL_CHECK = "MANUAL_CHECK";

    // 화면 승인 버튼용. 실제 승인 때는 잠근 행으로 다시 판단
    public boolean isApprovableBy(String loginId) {
        return PENDING.equals(transferStatus) && !createdBy.equals(loginId);
    }

    public boolean isInquirable() {
        return PROCESSING.equals(transferStatus) || MANUAL_CHECK.equals(transferStatus);
    }
}
