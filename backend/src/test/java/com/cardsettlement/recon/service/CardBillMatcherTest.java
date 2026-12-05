package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.recon.domain.CardBillLine;
import com.cardsettlement.recon.domain.CardTotal;
import com.cardsettlement.recon.domain.ReconItem;

class CardBillMatcherTest {

    @Test
    @DisplayName("총액·건수가 같으면 일치, 차이 금액은 0")
    void matchesWhenTotalAndCountAreSame() {
        List<ReconItem> items = CardBillMatcher.compareTotals(List.of(total("C01", 16500, 2)), List.of(total("C01", 16500, 2)));

        assertThat(items).extracting(ReconItem::level, ReconItem::cardCompanyCode, ReconItem::matchYn,
                        ReconItem::mismatchReason)
                .containsExactly(tuple("SUMMARY", "C01", "Y", null));
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("금액이 다르면 AMOUNT_DIFF이고 차이는 외부 − 우리. 금액과 건수가 같이 틀려도 사유는 AMOUNT_DIFF")
    void amountDiffWinsOverCountDiff() {
        List<ReconItem> items = CardBillMatcher.compareTotals(
                List.of(total("C01", 16500, 2), total("C02", 5000, 1)),
                List.of(total("C01", 17500, 2), total("C02", 8000, 2)));

        assertThat(items).extracting(ReconItem::cardCompanyCode, ReconItem::mismatchReason)
                .containsExactly(tuple("C01", "AMOUNT_DIFF"), tuple("C02", "AMOUNT_DIFF"));
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("1000");
        assertThat(items.get(1).differenceAmount()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("금액은 같고 건수만 다르면 COUNT_DIFF")
    void countDiff() {
        List<ReconItem> items = CardBillMatcher.compareTotals(List.of(total("C01", 10000, 2)), List.of(total("C01", 10000, 3)));

        assertThat(items).extracting(ReconItem::mismatchReason).containsExactly("COUNT_DIFF");
    }

    @Test
    @DisplayName("한쪽에만 있는 카드사는 ONLY_OURS·ONLY_EXTERNAL이고 없는 쪽 금액은 null, 차이는 없는 쪽을 0으로 계산")
    void onlyOneSide() {
        List<ReconItem> items = CardBillMatcher.compareTotals(List.of(total("C01", 7000, 1)), List.of(total("C02", 3000, 1)));

        assertThat(items).extracting(ReconItem::cardCompanyCode, ReconItem::mismatchReason, ReconItem::expectedAmount,
                        ReconItem::actualCount)
                .containsExactly(tuple("C01", "ONLY_OURS", new BigDecimal("7000"), null),
                        tuple("C02", "ONLY_EXTERNAL", null, 1));
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("-7000");
        assertThat(items.get(1).differenceAmount()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("승인 뒤 전액 취소만 있어 순액 0원·0건인 카드사는 한쪽에만 있어도 일치")
    void zeroOnlyOnOneSideMatches() {
        List<ReconItem> items = CardBillMatcher.compareTotals(List.of(total("C02", 0, 0)), List.of());

        assertThat(items).extracting(ReconItem::matchYn).containsExactly("Y");
    }

    @Test
    @DisplayName("건별 비교는 (승인번호, 구분)으로 맞추고 불일치만 돌려줌. 취소도 금액은 양수로 비교")
    void comparesLines() {
        List<CardBillLine> ours = List.of(line("A1", "APPROVAL", 11000), line("A2", "APPROVAL", 5500),
                line("A2", "CANCEL", 5500), line("A4", "APPROVAL", 3000));
        List<CardBillLine> billed = List.of(line("A1", "APPROVAL", 12000), line("A2", "APPROVAL", 5500),
                line("A2", "CANCEL", 5500), line("A3", "APPROVAL", 2200));

        List<ReconItem> items = CardBillMatcher.compareLines(ours, billed);

        assertThat(items).extracting(ReconItem::level, ReconItem::approvalNo, ReconItem::transactionType,
                        ReconItem::mismatchReason)
                .containsExactly(tuple("DETAIL", "A1", "APPROVAL", "AMOUNT_DIFF"),
                        tuple("DETAIL", "A3", "APPROVAL", "ONLY_EXTERNAL"),
                        tuple("DETAIL", "A4", "APPROVAL", "ONLY_OURS"));
        assertThat(items).extracting(item -> item.differenceAmount().longValueExact()).containsExactly(1000L, 2200L, -3000L);
        assertThat(items).allSatisfy(item -> assertThat(item.expectedCount()).isNull());
    }

    @Test
    @DisplayName("카드사가 한 거래를 두 줄로 청구하면 금액을 더해 비교해 AMOUNT_DIFF. 예외로 멈추지 않음")
    void duplicateBilledLinesAreSummed() {
        List<ReconItem> items = CardBillMatcher.compareLines(List.of(line("A1", "APPROVAL", 11000)),
                List.of(line("A1", "APPROVAL", 11000), line("A1", "APPROVAL", 11000)));

        assertThat(items).extracting(ReconItem::approvalNo, ReconItem::mismatchReason)
                .containsExactly(tuple("A1", "AMOUNT_DIFF"));
        assertThat(items.get(0).actualAmount()).isEqualByComparingTo("22000");
        assertThat(items.get(0).differenceAmount()).isEqualByComparingTo("11000");
    }

    private static CardTotal total(String company, long amount, int count) {
        return new CardTotal(company, BigDecimal.valueOf(amount), count);
    }

    private static CardBillLine line(String approvalNo, String type, long amount) {
        return new CardBillLine("C01", approvalNo, type, BigDecimal.valueOf(amount));
    }
}
