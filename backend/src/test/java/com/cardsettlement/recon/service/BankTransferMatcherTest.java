package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.recon.domain.TransferRecord;
import com.cardsettlement.recon.domain.TransferReconItem;

class BankTransferMatcherTest {

    @Test
    @DisplayName("이체번호, 금액, 상태가 같으면 일치. 은행 FAILED와 우리 FAILED도 일치")
    void matchesSameAmountAndStatus() {
        List<TransferReconItem> items = BankTransferMatcher.compare(
                List.of(ours("PT1", 4_520_000, "DONE"), ours("PT2", 980_000, "FAILED")),
                List.of(bank("PT1", 4_520_000, "DONE"), bank("PT2", 980_000, "FAILED")));

        assertThat(items).extracting(TransferReconItem::transferNo, TransferReconItem::matchYn,
                        TransferReconItem::mismatchReason)
                .containsExactly(tuple("PT1", "Y", null), tuple("PT2", "Y", null));
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("금액이 다르면 AMOUNT_DIFF, 차이는 은행 − 우리. 상태까지 달라도 사유는 AMOUNT_DIFF")
    void amountDiffWinsOverStatusDiff() {
        List<TransferReconItem> items = BankTransferMatcher.compare(
                List.of(ours("PT1", 1_000_000, "DONE"), ours("PT2", 500_000, "MANUAL_CHECK")),
                List.of(bank("PT1", 1_000_001, "DONE"), bank("PT2", 499_000, "DONE")));

        assertThat(items).extracting(TransferReconItem::mismatchReason).containsExactly("AMOUNT_DIFF", "AMOUNT_DIFF");
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("1");
        assertThat(items.get(1).differenceAmount()).isEqualByComparingTo("-1000");
    }

    @Test
    @DisplayName("우리 PROCESSING, MANUAL_CHECK, FAILED가 은행에서 DONE이면 STATUS_DIFF. 우리 DONE이 은행 FAILED여도 STATUS_DIFF")
    void statusDiff() {
        List<TransferReconItem> items = BankTransferMatcher.compare(
                List.of(ours("PT1", 100, "PROCESSING"), ours("PT2", 100, "MANUAL_CHECK"), ours("PT3", 100, "FAILED"),
                        ours("PT4", 100, "DONE")),
                List.of(bank("PT1", 100, "DONE"), bank("PT2", 100, "DONE"), bank("PT3", 100, "DONE"),
                        bank("PT4", 100, "FAILED")));

        assertThat(items).extracting(TransferReconItem::expectedStatus, TransferReconItem::actualStatus,
                        TransferReconItem::mismatchReason)
                .containsExactly(tuple("PROCESSING", "DONE", "STATUS_DIFF"), tuple("MANUAL_CHECK", "DONE", "STATUS_DIFF"),
                        tuple("FAILED", "DONE", "STATUS_DIFF"), tuple("DONE", "FAILED", "STATUS_DIFF"));
    }

    @Test
    @DisplayName("우리에게만 있으면 ONLY_OURS, 은행 쪽 금액과 상태는 null. 단 우리 FAILED는 은행이 처리하지 않은 것이라 일치")
    void onlyOurs() {
        List<TransferReconItem> items = BankTransferMatcher.compare(
                List.of(ours("PT1", 1_000_000, "DONE"), ours("PT2", 1_000_000, "PROCESSING"),
                        ours("PT3", 1_000_000, "FAILED")),
                List.of());

        assertThat(items).extracting(TransferReconItem::transferNo, TransferReconItem::actualAmount,
                        TransferReconItem::actualStatus, TransferReconItem::mismatchReason)
                .containsExactly(tuple("PT1", null, null, "ONLY_OURS"), tuple("PT2", null, null, "ONLY_OURS"),
                        tuple("PT3", null, null, null));
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("-1000000");
    }

    @Test
    @DisplayName("은행에만 있으면 상태와 상관없이 ONLY_EXTERNAL, 카드사와 우리 쪽 값은 null")
    void onlyExternal() {
        List<TransferReconItem> items = BankTransferMatcher.compare(List.of(),
                List.of(bank("PT9", 300_000, "DONE"), bank("PT8", 300_000, "FAILED")));

        assertThat(items).extracting(TransferReconItem::transferNo, TransferReconItem::cardCompanyCode,
                        TransferReconItem::expectedAmount, TransferReconItem::expectedStatus,
                        TransferReconItem::mismatchReason)
                .containsExactly(tuple("PT8", null, null, null, "ONLY_EXTERNAL"),
                        tuple("PT9", null, null, null, "ONLY_EXTERNAL"));
        assertThat(items.get(1).differenceAmount()).isEqualByComparingTo("300000");
    }

    @Test
    @DisplayName("같은 이체번호가 한쪽에 두 번 있으면 비교하지 않고 예외")
    void duplicateTransferNo() {
        assertThatThrownBy(() -> BankTransferMatcher.compare(List.of(),
                List.of(bank("PT1", 100, "DONE"), bank("PT1", 100, "DONE"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("은행 금액은 0보다 큰 원 단위 정수, 15자리 이하만 받음. 1000.00처럼 소수 자리가 0이면 정수로 봄")
    void wonAmount() {
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("1000"))).isTrue();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("1000.00"))).isTrue();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("1E+3"))).isTrue();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("999999999999999"))).isTrue();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("1000.5"))).isFalse();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("1000000000000000"))).isFalse();
        assertThat(BankTransferReconService.isWonAmount(BigDecimal.ZERO)).isFalse();
        assertThat(BankTransferReconService.isWonAmount(new BigDecimal("-1"))).isFalse();
        assertThat(BankTransferReconService.isWonAmount(null)).isFalse();
    }

    private static TransferRecord ours(String transferNo, long amount, String status) {
        return new TransferRecord(transferNo, "C01", BigDecimal.valueOf(amount), status);
    }

    private static TransferRecord bank(String transferNo, long amount, String status) {
        return new TransferRecord(transferNo, null, BigDecimal.valueOf(amount), status);
    }
}
