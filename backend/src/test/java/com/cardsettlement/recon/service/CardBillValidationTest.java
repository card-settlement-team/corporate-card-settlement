package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.recon.domain.CardTotal;
import com.cardsettlement.recon.dto.CardBillResponse;

class CardBillValidationTest {

    private static final YearMonth MONTH = YearMonth.of(2026, 11);
    private static final Set<String> KNOWN = Set.of("C01", "C02");

    @Test
    @DisplayName("요청한 달, 등록된 카드사, 원 단위 금액이면 받아들임. 1000.00처럼 소수 자리가 0이면 원 단위로 봄")
    void acceptsValidBill() {
        List<CardTotal> bills = CardBillReconService.validatedBills(
                response("2026-11", item("C01", "16500", 2), item("C02", "1000.00", 1)), MONTH, KNOWN);

        assertThat(bills).extracting(CardTotal::cardCompanyCode).containsExactly("C01", "C02");
    }

    @Test
    @DisplayName("다른 달 청구 내역이나 빈 본문은 거부")
    void rejectsOtherMonth() {
        assertRejected(response("2026-10", item("C01", "16500", 2)), "응답 월 불일치");
        assertRejected(null, "응답 월 불일치");
        assertRejected(new CardBillResponse("2026-11", null), "응답 월 불일치");
    }

    @Test
    @DisplayName("카드사 코드가 비었거나 중복이거나 등록되지 않았으면 거부")
    void rejectsBadCompany() {
        assertRejected(response("2026-11", item(" ", "1000", 1)), "카드사 코드 없음 또는 중복");
        assertRejected(response("2026-11", item("C01", "1000", 1), item("C01", "2000", 1)), "카드사 코드 없음 또는 중복");
        assertRejected(response("2026-11", item("C99", "1000", 1)), "등록되지 않은 카드사 C99");
    }

    @Test
    @DisplayName("청구 총액·건수가 빠졌거나 원 미만 금액이면 반올림하지 않고 거부")
    void rejectsMissingOrFractionalAmount() {
        assertRejected(response("2026-11", item("C01", null, 1)), "청구 총액·건수 누락");
        assertRejected(response("2026-11", new CardBillResponse.Item("C01", new BigDecimal("1000"), null)),
                "청구 총액·건수 누락");
        assertRejected(response("2026-11", item("C01", "1000.5", 1)), "원 미만 청구 총액");
    }

    private static void assertRejected(CardBillResponse response, String reason) {
        assertThatThrownBy(() -> CardBillReconService.validatedBills(response, MONTH, KNOWN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("카드사 청구 내역 거부 마감월=2026-11")
                .hasMessageContaining(reason);
    }

    private static CardBillResponse response(String month, CardBillResponse.Item... items) {
        return new CardBillResponse(month, Arrays.asList(items));
    }

    private static CardBillResponse.Item item(String company, String amount, Integer count) {
        return new CardBillResponse.Item(company, amount == null ? null : new BigDecimal(amount), count);
    }
}
