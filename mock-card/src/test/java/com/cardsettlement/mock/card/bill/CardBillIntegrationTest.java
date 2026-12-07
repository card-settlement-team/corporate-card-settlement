package com.cardsettlement.mock.card.bill;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.mock.card.bill.dto.CardBillDetailResponse;
import com.cardsettlement.mock.card.bill.dto.CardBillResponse;
import com.cardsettlement.mock.card.common.trace.TraceIdFilter;
import com.cardsettlement.mock.card.sim.dto.CardSimModeRequest;
import com.cardsettlement.mock.card.sim.dto.CardSimModeResponse;
import com.cardsettlement.mock.card.support.PostgresTestSupport;

class CardBillIntegrationTest extends PostgresTestSupport {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedTransactions() {
        jdbcTemplate.update("DELETE FROM mock_card_transaction");
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);

        // 2026-12 C01: 승인 500,000 + 승인 300,000 - 취소 300,000 = 순액 500,000 (건수 1)
        insertTx("C01", "APP-C01-001", "APPROVAL", "CARD-C01-01", "1111",
                "2026-12-05T12:00:00+09:00", 500_000, 454_545, 45_455, "강남식당");
        insertTx("C01", "APP-C01-002", "APPROVAL", "CARD-C01-01", "1111",
                "2026-12-10T15:30:00+09:00", 300_000, 272_727, 27_273, "오피스마트");
        insertTx("C01", "APP-C01-002", "CANCEL", "CARD-C01-01", "1111",
                "2026-12-11T09:00:00+09:00", 300_000, 272_727, 27_273, "오피스마트");

        // 2026-12 C02: 승인 120,000 = 순액 120,000 (건수 1)
        insertTx("C02", "APP-C02-001", "APPROVAL", "CARD-C02-01", "2222",
                "2026-12-20T18:00:00+09:00", 120_000, 109_091, 10_909, "클라우드서비스");

        // 2027-01 C01 (다른 월 거래 — 2026-12 청구에 포함되면 안 됨)
        insertTx("C01", "APP-C01-NEXT", "APPROVAL", "CARD-C01-01", "1111",
                "2027-01-01T00:00:00+09:00", 999_000, 908_182, 90_818, "다음달가맹점");
    }

    @AfterEach
    void resetMode() {
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);
    }

    @Test
    void seedCardCompaniesMatchMainServerReferenceData() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT card_company_code, card_company_name FROM card_company ORDER BY card_company_code");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("card_company_code", "C01").containsEntry("card_company_name", "모의카드사 A");
        assertThat(rows.get(1)).containsEntry("card_company_code", "C02").containsEntry("card_company_name", "모의카드사 B");
    }

    @Test
    void calculatesMonthlyBillsSubtractingCancelsAndExcludingOtherMonths() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(TraceIdFilter.HEADER, "trace-card-bill-001");

        ResponseEntity<CardBillResponse> resp = restTemplate.exchange(
                "/bills?month=2026-12", HttpMethod.GET, new HttpEntity<>(headers), CardBillResponse.class);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getHeaders().getFirst(TraceIdFilter.HEADER)).isEqualTo("trace-card-bill-001");
        CardBillResponse body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.month()).isEqualTo("2026-12");
        assertThat(body.items()).hasSize(2);

        CardBillResponse.Item c01 = body.items().get(0);
        assertThat(c01.cardCompanyCode()).isEqualTo("C01");
        assertThat(c01.billTotalAmount()).isEqualByComparingTo("500000");
        assertThat(c01.billTotalAmount().stripTrailingZeros().scale()).isLessThanOrEqualTo(0);
        assertThat(c01.billCount()).isEqualTo(1);

        CardBillResponse.Item c02 = body.items().get(1);
        assertThat(c02.cardCompanyCode()).isEqualTo("C02");
        assertThat(c02.billTotalAmount()).isEqualByComparingTo("120000");
        assertThat(c02.billCount()).isEqualTo(1);
    }

    @Test
    void returnsPaginatedBillDetailsWithPositiveCancelAmountMatchingBillTotal() {
        ResponseEntity<CardBillDetailResponse> page1 = restTemplate.getForEntity(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=1&size=2", CardBillDetailResponse.class);
        ResponseEntity<CardBillDetailResponse> page2 = restTemplate.getForEntity(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=2&size=2", CardBillDetailResponse.class);

        assertThat(page1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page1.getBody().totalCount()).isEqualTo(3);
        assertThat(page1.getBody().items()).hasSize(2);

        assertThat(page2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page2.getBody().totalCount()).isEqualTo(3);
        assertThat(page2.getBody().items()).hasSize(1);

        List<CardBillDetailResponse.Item> all = new ArrayList<>();
        all.addAll(page1.getBody().items());
        all.addAll(page2.getBody().items());

        // 취소 거래도 billedAmount는 양수
        CardBillDetailResponse.Item cancelItem = all.stream()
                .filter(i -> "CANCEL".equals(i.transactionType()))
                .findFirst()
                .orElseThrow();
        assertThat(cancelItem.billedAmount()).isEqualByComparingTo("300000");

        // 상세 순액 합계 == GET /bills 총액
        BigDecimal netFromDetails = sumNet(all);
        assertThat(netFromDetails).isEqualByComparingTo("500000");
    }

    @Test
    void wrongBillModeIsConsistentAcrossTotalAndDetailsDoesNotAccumulateAndRestoresOnNormal() {
        ResponseEntity<CardSimModeResponse> modeResp = restTemplate.postForEntity(
                "/sim/mode",
                new CardSimModeRequest("WRONG_BILL", new BigDecimal("10000"), "C01"),
                CardSimModeResponse.class);
        assertThat(modeResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modeResp.getBody().server()).isEqualTo("CARD");
        assertThat(modeResp.getBody().mode()).isEqualTo("WRONG_BILL");
        assertThat(modeResp.getBody().delayMillis()).isNull();
        assertThat(modeResp.getBody().changedAt()).isNotNull();

        // 반복 조회 3회에도 오류 금액이 누적되지 않음
        for (int i = 0; i < 3; i++) {
            CardBillResponse bills = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
            assertThat(bills.items().get(0).billTotalAmount()).isEqualByComparingTo("510000");
            assertThat(bills.items().get(1).billTotalAmount()).isEqualByComparingTo("120000");
        }

        // 청구 상세 합계도 510,000으로 총액과 정확히 일치
        CardBillDetailResponse details = restTemplate.getForObject(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=1&size=1000", CardBillDetailResponse.class);
        assertThat(sumNet(details.items())).isEqualByComparingTo("510000");
        CardBillDetailResponse.Item targetLine = details.items().stream()
                .filter(item -> "APP-C01-001".equals(item.approvalNo()))
                .findFirst()
                .orElseThrow();
        assertThat(targetLine.billedAmount()).isEqualByComparingTo("510000");

        // NORMAL 복귀 시 원본 청구 금액(500,000) 즉시 복원
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);
        CardBillResponse restoredBills = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        CardBillDetailResponse restoredDetails = restTemplate.getForObject(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=1&size=1000", CardBillDetailResponse.class);
        assertThat(restoredBills.items().get(0).billTotalAmount()).isEqualByComparingTo("500000");
        assertThat(sumNet(restoredDetails.items())).isEqualByComparingTo("500000");
    }

    @Test
    void wrongBillModeWithoutExplicitTargetAdjustsFirstApprovalConsistently() {
        restTemplate.postForEntity(
                "/sim/mode", new CardSimModeRequest("WRONG_BILL", null, null), CardSimModeResponse.class);

        CardBillResponse bills = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        CardBillDetailResponse c01Details = restTemplate.getForObject(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=1&size=1000", CardBillDetailResponse.class);
        CardBillDetailResponse c02Details = restTemplate.getForObject(
                "/bills/details?month=2026-12&cardCompanyCode=C02&page=1&size=1000", CardBillDetailResponse.class);

        assertThat(bills.items().get(0).billTotalAmount()).isEqualByComparingTo(sumNet(c01Details.items()));
        assertThat(bills.items().get(1).billTotalAmount()).isEqualByComparingTo(sumNet(c02Details.items()));
        assertThat(bills.items().get(0).billTotalAmount()).isEqualByComparingTo("501000");
        assertThat(bills.items().get(1).billTotalAmount()).isEqualByComparingTo("120000");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsInvalidParametersAndInvalidModes() {
        ResponseEntity<Map> badMonth = restTemplate.getForEntity("/bills?month=202612", Map.class);
        assertThat(badMonth.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badMonth.getBody().get("code")).isEqualTo("INVALID_REQUEST");

        ResponseEntity<Map> badPage = restTemplate.getForEntity(
                "/bills/details?month=2026-12&cardCompanyCode=C01&page=0", Map.class);
        assertThat(badPage.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badPage.getBody().get("code")).isEqualTo("INVALID_REQUEST");

        ResponseEntity<Map> badMode = restTemplate.postForEntity(
                "/sim/mode", new CardSimModeRequest("UNKNOWN_MODE", null, null), Map.class);
        assertThat(badMode.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badMode.getBody().get("code")).isEqualTo("INVALID_MODE");

        ResponseEntity<Map> fractionalDiff = restTemplate.postForEntity(
                "/sim/mode", new CardSimModeRequest("WRONG_BILL", new BigDecimal("100.5"), null), Map.class);
        assertThat(fractionalDiff.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fractionalDiff.getBody().get("code")).isEqualTo("INVALID_REQUEST");
    }

    private BigDecimal sumNet(List<CardBillDetailResponse.Item> items) {
        BigDecimal sum = BigDecimal.ZERO;
        for (CardBillDetailResponse.Item item : items) {
            sum = "APPROVAL".equals(item.transactionType())
                    ? sum.add(item.billedAmount())
                    : sum.subtract(item.billedAmount());
        }
        return sum;
    }

    private void insertTx(String company, String approvalNo, String type, String cardRefNo, String last4,
                          String transactedAtIso, long total, long supply, long vat, String merchant) {
        jdbcTemplate.update(
                """
                INSERT INTO mock_card_transaction (
                    card_company_code, approval_no, transaction_type, card_ref_no, card_no_last4,
                    transacted_at, total_amount, supply_amount, vat_amount, merchant_name
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                company, approvalNo, type, cardRefNo, last4,
                OffsetDateTime.parse(transactedAtIso),
                BigDecimal.valueOf(total), BigDecimal.valueOf(supply), BigDecimal.valueOf(vat), merchant);
    }
}
