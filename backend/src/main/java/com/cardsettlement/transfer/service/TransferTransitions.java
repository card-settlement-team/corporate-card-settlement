package com.cardsettlement.transfer.service;

import static com.cardsettlement.transfer.domain.PaymentTransfer.MANUAL_CHECK;
import static com.cardsettlement.transfer.domain.PaymentTransfer.PROCESSING;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.cardsettlement.transfer.domain.BankResult;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;
import com.cardsettlement.transfer.domain.TransferUpdate;

/**
 * 은행 응답을 이체 상태 변경과 이력으로 바꾸는 규칙. 확정 응답이 아니면 실패로 두지 않고 처리 중으로 둠.
 */
final class TransferTransitions {

    static final int MAX_INQUIRY_COUNT = 5;
    static final Duration INQUIRY_INTERVAL = Duration.ofSeconds(30);

    record Event(String eventType, String fromStatus, String toStatus, Integer inquirySeq, BankResult result,
                 String detail) {
    }

    record Transition(TransferUpdate update, List<Event> events) {
    }

    private TransferTransitions() {
    }

    /**
     * 이체 요청 직후. 은행이 DONE·FAILED로 답하면 확정, 시간 초과·5xx는 PROCESSING으로 두고 30초 뒤 재조회.
     */
    static Transition afterRequest(PaymentTransfer transfer, BankResult result, LocalDateTime now, String by) {
        // 타임아웃이어도 은행은 이체했을 수 있음 → 실패 말고 처리 중
        String to = result.confirmedStatus() != null ? result.confirmedStatus() : PROCESSING;
        LocalDateTime next = PROCESSING.equals(to) ? now.plus(INQUIRY_INTERVAL) : null;
        String eventType = result.noResponse() ? TransferHistory.TIMEOUT : TransferHistory.RESPONSE;
        return new Transition(update(transfer, to, transfer.inquiryCount(), next, transfer.lastInquiryAt(), result, now, by),
                List.of(new Event(eventType, transfer.transferStatus(), to, null, result, result.detail())));
    }

    /**
     * 30초 재조회 한 차례. 은행이 모르는 번호(404)면 같은 이체번호로 재전송하고, 재전송도 이 차례에 셈.
     * 5번째에도 확정되지 않으면 MANUAL_CHECK.
     */
    static Transition afterInquiry(PaymentTransfer transfer, BankResult inquiry, BankResult resend,
                                   LocalDateTime now, String by) {
        int seq = transfer.inquiryCount() + 1;
        List<Event> events = new ArrayList<>();
        BankResult decided = inquiry;
        String to;
        if (inquiry.kind() == BankResult.Kind.NOT_FOUND) {
            events.add(new Event(TransferHistory.INQUIRY, PROCESSING, PROCESSING, seq, inquiry, inquiry.detail()));
            to = statusOr(resend, PROCESSING);
            events.add(new Event(TransferHistory.RESEND, PROCESSING, to, seq, resend, resend.detail()));
            decided = resend;
        } else {
            to = statusOr(inquiry, PROCESSING);
            events.add(new Event(TransferHistory.INQUIRY, PROCESSING, to, seq, inquiry, inquiry.detail()));
        }
        if (PROCESSING.equals(to) && seq >= MAX_INQUIRY_COUNT) {
            events.add(new Event(TransferHistory.MANUAL_CHECK, PROCESSING, MANUAL_CHECK, seq, null,
                    "재조회 " + MAX_INQUIRY_COUNT + "회 동안 확정되지 않음"));
            to = MANUAL_CHECK;
        }
        // 처리 중이 된 시각 + 30초 × 재조회 횟수
        LocalDateTime next = PROCESSING.equals(to) ? transfer.nextInquiryAt().plus(INQUIRY_INTERVAL) : null;
        return new Transition(update(transfer, to, seq, next, now, decided, now, by), events);
    }

    /**
     * [다시 조회]. 재조회 횟수와 다음 재조회 시각은 바꾸지 않음. 확정되지 않으면 상태 그대로.
     */
    static Transition afterManualInquiry(PaymentTransfer transfer, BankResult inquiry, BankResult resend,
                                         LocalDateTime now, String by) {
        String from = transfer.transferStatus();
        List<Event> events = new ArrayList<>();
        BankResult decided = inquiry;
        String to;
        if (inquiry.kind() == BankResult.Kind.NOT_FOUND) {
            events.add(new Event(TransferHistory.MANUAL_INQUIRY, from, from, null, inquiry, inquiry.detail()));
            to = statusOr(resend, from);
            events.add(new Event(TransferHistory.RESEND, from, to, null, resend, resend.detail()));
            decided = resend;
        } else {
            to = statusOr(inquiry, from);
            events.add(new Event(TransferHistory.MANUAL_INQUIRY, from, to, null, inquiry, inquiry.detail()));
        }
        LocalDateTime next = PROCESSING.equals(to) ? transfer.nextInquiryAt() : null;
        return new Transition(update(transfer, to, transfer.inquiryCount(), next, now, decided, now, by), events);
    }

    /**
     * 은행 호출 결과를 반영하지 못한 채 REQUESTED로 남은 이체. 호출 중에 서버가 죽었을 수 있어 재조회 대상으로.
     */
    static Transition afterRequestLost(PaymentTransfer transfer, LocalDateTime now, String by) {
        return new Transition(
                update(transfer, PROCESSING, transfer.inquiryCount(), now.plus(INQUIRY_INTERVAL),
                        transfer.lastInquiryAt(), null, now, by),
                List.of(new Event(TransferHistory.TIMEOUT, transfer.transferStatus(), PROCESSING, null, null,
                        "요청 결과를 반영하지 못하고 남음. 은행 처리 여부 모름")));
    }

    private static String statusOr(BankResult result, String otherwise) {
        String confirmed = result.confirmedStatus();
        return confirmed != null ? confirmed : otherwise;
    }

    private static TransferUpdate update(PaymentTransfer transfer, String to, int inquiryCount, LocalDateTime next,
                                         LocalDateTime lastInquiryAt, BankResult result, LocalDateTime now, String by) {
        boolean completed = PaymentTransfer.DONE.equals(to) || PaymentTransfer.FAILED.equals(to);
        boolean hasResult = result != null && result.resultCode() != null;
        return new TransferUpdate(transfer.paymentTransferId(), transfer.transferStatus(), transfer.inquiryCount(),
                to, inquiryCount, next, lastInquiryAt, transfer.requestedAt(),
                completed ? now : transfer.completedAt(),
                result != null && result.bankTransactionNo() != null ? result.bankTransactionNo()
                        : transfer.bankTransactionNo(),
                hasResult ? result.resultCode() : transfer.bankResultCode(),
                hasResult ? result.resultMessage() : transfer.bankResultMessage(),
                by);
    }
}
