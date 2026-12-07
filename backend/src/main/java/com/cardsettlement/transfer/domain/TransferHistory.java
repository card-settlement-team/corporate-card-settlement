package com.cardsettlement.transfer.domain;

import java.time.LocalDateTime;

/**
 * payment_transfer_history 한 행. 요청·응답·시간 초과·재조회·재전송을 사건마다 한 줄씩 쌓음(수정 불가).
 */
public record TransferHistory(
        long paymentTransferId,
        String eventType,
        String fromStatus,
        String toStatus,
        Integer inquirySeq,
        Integer httpStatus,
        String bankResultCode,
        String detailMessage,
        String traceId,
        LocalDateTime occurredAt,
        String createdBy) {

    public static final String CREATE = "CREATE";
    public static final String REQUEST = "REQUEST";
    public static final String RESPONSE = "RESPONSE";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String INQUIRY = "INQUIRY";
    public static final String RESEND = "RESEND";
    public static final String MANUAL_INQUIRY = "MANUAL_INQUIRY";
    public static final String MANUAL_CHECK = "MANUAL_CHECK";
}
