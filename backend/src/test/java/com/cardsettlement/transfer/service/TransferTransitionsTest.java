package com.cardsettlement.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.transfer.domain.BankResult;
import com.cardsettlement.transfer.domain.BankResult.Kind;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.dto.BankTransferResponse;
import com.cardsettlement.transfer.service.TransferTransitions.Transition;

/**
 * 인터페이스 정의서 '응답 불명 처리' 표의 줄마다 상태 전이를 확인. DB·은행 없이 규칙만.
 */
class TransferTransitionsTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0, 0);
    private static final BankResult DONE = new BankResult(Kind.DONE, 200, "B1", "0000", "정상 처리", null);
    private static final BankResult NOT_FOUND = new BankResult(Kind.NOT_FOUND, 404, null, "TRANSFER_NOT_FOUND", null, null);
    private static final BankResult TIMEOUT = new BankResult(Kind.UNKNOWN, null, null, null, null, "request timed out");
    private static final BankResult SERVER_ERROR = new BankResult(Kind.UNKNOWN, 503, null, null, null, "처리 여부 모름");

    @Test
    @DisplayName("요청 시간 초과는 FAILED가 아니라 PROCESSING, 다음 재조회는 30초 뒤")
    void timeoutIsProcessing() {
        Transition t = TransferTransitions.afterRequest(transfer("REQUESTED", 0, null), TIMEOUT, NOW, "u");

        assertThat(t.update().toStatus()).isEqualTo("PROCESSING");
        assertThat(t.update().nextInquiryAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(t.update().completedAt()).isNull();
        assertThat(t.events()).extracting(TransferTransitions.Event::eventType).containsExactly("TIMEOUT");
    }

    @Test
    @DisplayName("요청 5xx도 처리 여부를 모르므로 PROCESSING(사건은 RESPONSE)")
    void serverErrorIsProcessing() {
        Transition t = TransferTransitions.afterRequest(transfer("REQUESTED", 0, null), SERVER_ERROR, NOW, "u");

        assertThat(t.update().toStatus()).isEqualTo("PROCESSING");
        assertThat(t.events()).extracting(TransferTransitions.Event::eventType).containsExactly("RESPONSE");
    }

    @Test
    @DisplayName("요청 응답 DONE·FAILED·409는 그대로 확정, 완료 일시와 은행 결과를 남김")
    void confirmedResponses() {
        Transition done = TransferTransitions.afterRequest(transfer("REQUESTED", 0, null), DONE, NOW, "u");
        Transition failed = TransferTransitions.afterRequest(transfer("REQUESTED", 0, null),
                new BankResult(Kind.FAILED, 200, null, "1001", "잔액 부족", null), NOW, "u");
        Transition conflict = TransferTransitions.afterRequest(transfer("REQUESTED", 0, null),
                new BankResult(Kind.MANUAL_CHECK, 409, null, "IDEMPOTENCY_KEY_REUSED", null, null), NOW, "u");

        assertThat(done.update().toStatus()).isEqualTo("DONE");
        assertThat(done.update().completedAt()).isEqualTo(NOW);
        assertThat(done.update().bankTransactionNo()).isEqualTo("B1");
        assertThat(failed.update().toStatus()).isEqualTo("FAILED");
        assertThat(failed.update().bankResultCode()).isEqualTo("1001");
        assertThat(conflict.update().toStatus()).isEqualTo("MANUAL_CHECK");
        assertThat(conflict.update().completedAt()).isNull();
        assertThat(conflict.update().nextInquiryAt()).isNull();
    }

    @Test
    @DisplayName("재조회 404면 재전송 결과로 확정하고 재조회 횟수는 1만 오름")
    void notFoundResends() {
        Transition t = TransferTransitions.afterInquiry(transfer("PROCESSING", 2, NOW), NOT_FOUND, DONE, NOW, "BATCH");

        assertThat(t.update().toStatus()).isEqualTo("DONE");
        assertThat(t.update().inquiryCount()).isEqualTo(3);
        assertThat(t.events()).extracting(e -> e.eventType() + " " + e.toStatus() + " " + e.inquirySeq())
                .containsExactly("INQUIRY PROCESSING 3", "RESEND DONE 3");
    }

    @Test
    @DisplayName("재조회 실패면 PROCESSING 유지, 다음 재조회는 직전 예정 시각 + 30초. 5번째면 MANUAL_CHECK")
    void unknownInquiry() {
        Transition third = TransferTransitions.afterInquiry(transfer("PROCESSING", 2, NOW), TIMEOUT, null,
                NOW.plusSeconds(1), "BATCH");
        Transition fifth = TransferTransitions.afterInquiry(transfer("PROCESSING", 4, NOW), SERVER_ERROR, null,
                NOW, "BATCH");

        assertThat(third.update().toStatus()).isEqualTo("PROCESSING");
        assertThat(third.update().inquiryCount()).isEqualTo(3);
        assertThat(third.update().nextInquiryAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(fifth.update().toStatus()).isEqualTo("MANUAL_CHECK");
        assertThat(fifth.update().nextInquiryAt()).isNull();
        assertThat(fifth.events()).extracting(TransferTransitions.Event::eventType)
                .containsExactly("INQUIRY", "MANUAL_CHECK");
    }

    @Test
    @DisplayName("[다시 조회]는 재조회 횟수·다음 재조회 시각을 바꾸지 않고, 확정되지 않으면 상태 그대로")
    void manualInquiry() {
        Transition unknown = TransferTransitions.afterManualInquiry(transfer("MANUAL_CHECK", 5, null), TIMEOUT, null,
                NOW, "u");
        Transition done = TransferTransitions.afterManualInquiry(transfer("PROCESSING", 1, NOW), DONE, null, NOW, "u");

        assertThat(unknown.update().toStatus()).isEqualTo("MANUAL_CHECK");
        assertThat(unknown.update().inquiryCount()).isEqualTo(5);
        assertThat(unknown.events()).extracting(TransferTransitions.Event::eventType).containsExactly("MANUAL_INQUIRY");
        assertThat(done.update().toStatus()).isEqualTo("DONE");
        assertThat(done.update().inquiryCount()).isEqualTo(1);
        assertThat(done.update().nextInquiryAt()).isNull();
    }

    @Test
    @DisplayName("상태 조회 금액이 이체 금액과 다르면 MANUAL_CHECK. 금액 비교는 소수 자릿수와 무관(compareTo)")
    void inquiryAmountCheck() {
        PaymentTransfer transfer = transfer("PROCESSING", 0, NOW);
        BankTransferResponse sameAmount = new BankTransferResponse(transfer.transferNo(), "DONE", new BigDecimal("1000.00"),
                "B1", "0000", "정상 처리", null);
        BankTransferResponse otherAmount = new BankTransferResponse(transfer.transferNo(), "DONE", new BigDecimal("1001"),
                "B1", "0000", "정상 처리", null);
        BankTransferResponse otherTransfer = new BankTransferResponse("PT20261208999999", "DONE", new BigDecimal("1000"),
                "B1", "0000", "정상 처리", null);

        assertThat(BankTransferClient.ofInquiryResponse(transfer, sameAmount).kind()).isEqualTo(Kind.DONE);
        assertThat(BankTransferClient.ofInquiryResponse(transfer, otherAmount).kind()).isEqualTo(Kind.MANUAL_CHECK);
        assertThat(BankTransferClient.ofInquiryResponse(transfer, otherTransfer).kind()).isEqualTo(Kind.UNKNOWN);
    }

    @Test
    @DisplayName("이체번호는 PT + 요청일 + 일련번호 6자리")
    void transferNo() {
        assertThat(TransferService.transferNo(NOW.toLocalDate(), 42)).isEqualTo("PT20261208000042");
        assertThat(TransferService.transferNo(NOW.toLocalDate(), 1_234_567)).isEqualTo("PT20261208234567");
    }

    private static PaymentTransfer transfer(String status, int inquiryCount, LocalDateTime nextInquiryAt) {
        return new PaymentTransfer(1L, "PT20261208000001", "C01", "모의카드사 A", "202611", 10L, 20L,
                new BigDecimal("1000"), "999", "100-000-000001", "999", "110-200-300001", "모의카드사A", status,
                inquiryCount, nextInquiryAt, null, NOW.minusSeconds(3), null, null, null, null, "finance.lee",
                "finance.park", NOW.minusSeconds(3));
    }
}
