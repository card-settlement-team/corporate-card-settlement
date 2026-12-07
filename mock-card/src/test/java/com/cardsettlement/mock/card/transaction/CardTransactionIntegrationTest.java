package com.cardsettlement.mock.card.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.mock.card.bill.dto.CardBillDetailResponse;
import com.cardsettlement.mock.card.bill.dto.CardBillResponse;
import com.cardsettlement.mock.card.sim.dto.CardSimModeRequest;
import com.cardsettlement.mock.card.sim.dto.CardSimModeResponse;
import com.cardsettlement.mock.card.support.PostgresTestSupport;
import com.cardsettlement.mock.card.transaction.dto.CardTransactionItem;
import com.cardsettlement.mock.card.transaction.dto.CardTransactionPage;
import com.cardsettlement.mock.card.transaction.dto.SimCardListResponse;
import com.cardsettlement.mock.card.transaction.dto.SimRecentTransactionResponse;
import com.cardsettlement.mock.card.transaction.dto.SimTransactionRequest;
import com.cardsettlement.mock.card.transaction.dto.SimTransactionResponse;
import com.cardsettlement.mock.card.transaction.mapper.CardTransactionMapper;

class CardTransactionIntegrationTest extends PostgresTestSupport {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CardTransactionMapper transactionMapper;

    @BeforeEach
    void cleanTransactions() {
        jdbcTemplate.update("DELETE FROM mock_card_transaction");
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);
    }

    @AfterEach
    void resetMode() {
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);
    }

    @Test
    void seedsTenSharedCorporateCardsWithV007Last4AndSupportsCompanyFilter() {
        SimCardListResponse all = restTemplate.getForObject("/sim/cards", SimCardListResponse.class);
        assertThat(all.items()).hasSize(10);
        assertThat(all.items().get(0).cardRefNo()).isEqualTo("C01-0000000001");
        assertThat(all.items().get(0).cardNoLast4()).isEqualTo("1001");
        assertThat(all.items().get(0).holderName()).isEqualTo("김팀장");
        assertThat(all.items().get(6).cardRefNo()).isEqualTo("C01-0000000007");
        assertThat(all.items().get(6).cardNoLast4()).isEqualTo("1007");
        assertThat(all.items().get(6).holderName()).isEqualTo("김직원");
        assertThat(all.items().get(7).cardRefNo()).isEqualTo("C02-0000000001");
        assertThat(all.items().get(7).cardNoLast4()).isEqualTo("2001");
        assertThat(all.items().get(7).holderName()).isEqualTo("이재무");
        assertThat(all.items().get(9).cardRefNo()).isEqualTo("C02-0000000003");
        assertThat(all.items().get(9).cardNoLast4()).isEqualTo("2003");
        assertThat(all.items().get(9).holderName()).isEqualTo("윤영업");
        assertThat(all.items()).extracting(item -> item.holderName())
                .containsExactly("김팀장", "이영업", "박영업", "강팀장", "한영업", "서팀장", "김직원", "이재무", "오개발", "윤영업");

        SimCardListResponse c01 = restTemplate.getForObject("/sim/cards?cardCompanyCode=C01", SimCardListResponse.class);
        SimCardListResponse c02 = restTemplate.getForObject("/sim/cards?cardCompanyCode=C02", SimCardListResponse.class);
        assertThat(c01.items()).hasSize(7);
        assertThat(c02.items()).hasSize(3);
    }

    @Test
    void createsApprovalWithoutCompanyCodeAndCancelAndReflectsInBillsAndRecentApprovals() {
        OffsetDateTime txTime = OffsetDateTime.parse("2026-12-05T12:00:00+09:00");
        // v0.0.7 IF-SIM-002: cardCompanyCode 생략 가능, HTTP 200 + {"item": ...} 응답
        SimTransactionRequest approvalReq = new SimTransactionRequest(
                "APPROVAL", null, "C01-0000000007", null,
                new BigDecimal("33000"), null, null, "한식당 다온", null, txTime);

        ResponseEntity<SimTransactionResponse> approvalResp =
                restTemplate.postForEntity("/sim/transactions", approvalReq, SimTransactionResponse.class);
        assertThat(approvalResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        CardTransactionItem approved = approvalResp.getBody().item();
        assertThat(approved).isNotNull();
        assertThat(approved.cardCompanyCode()).isEqualTo("C01");
        assertThat(approved.cardNoLast4()).isEqualTo("1007");
        assertThat(approved.approvalNo()).matches("APP\\d{8}");
        assertThat(approved.totalAmount()).isEqualByComparingTo("33000");
        assertThat(approved.supplyAmount()).isEqualByComparingTo("30000");
        assertThat(approved.vatAmount()).isEqualByComparingTo("3000");
        assertThat(approved.transactedAt()).isEqualTo(txTime);

        // 청구액 반영 확인
        CardBillResponse billsAfterApproval = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        assertThat(billsAfterApproval.items()).hasSize(1);
        assertThat(billsAfterApproval.items().get(0).billTotalAmount()).isEqualByComparingTo("33000");
        assertThat(billsAfterApproval.items().get(0).billCount()).isEqualTo(1);

        // 최근 미취소 승인 거래 조회 (cardRefNo 필터 포함)
        SimRecentTransactionResponse recent = restTemplate.getForObject("/sim/transactions", SimRecentTransactionResponse.class);
        assertThat(recent.items()).hasSize(1);
        assertThat(recent.items().get(0).approvalNo()).isEqualTo(approved.approvalNo());

        SimRecentTransactionResponse byCard = restTemplate.getForObject(
                "/sim/transactions?cardRefNo=C01-0000000007", SimRecentTransactionResponse.class);
        SimRecentTransactionResponse byOtherCard = restTemplate.getForObject(
                "/sim/transactions?cardRefNo=C01-0000000002", SimRecentTransactionResponse.class);
        assertThat(byCard.items()).hasSize(1);
        assertThat(byOtherCard.items()).isEmpty();

        // 전액 취소 (cardCompanyCode 생략)
        SimTransactionRequest cancelReq = new SimTransactionRequest(
                "CANCEL", null, "C01-0000000007", approved.approvalNo(),
                null, null, null, null, null, OffsetDateTime.parse("2026-12-06T12:00:00+09:00"));
        ResponseEntity<SimTransactionResponse> cancelResp =
                restTemplate.postForEntity("/sim/transactions", cancelReq, SimTransactionResponse.class);
        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelResp.getBody().item().transactionType()).isEqualTo("CANCEL");
        assertThat(cancelResp.getBody().item().totalAmount()).isEqualByComparingTo("33000");

        // 취소 후 청구 순액 0원, 미취소 승인 목록 0건
        CardBillResponse billsAfterCancel = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        assertThat(billsAfterCancel.items().get(0).billTotalAmount()).isEqualByComparingTo("0");
        assertThat(billsAfterCancel.items().get(0).billCount()).isEqualTo(0);

        SimRecentTransactionResponse recentAfterCancel =
                restTemplate.getForObject("/sim/transactions", SimRecentTransactionResponse.class);
        assertThat(recentAfterCancel.items()).isEmpty();
    }

    @Test
    void concurrentDuplicateCancelsCreateExactlyOneCancelRecord() throws Exception {
        CardTransactionItem approved = restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000002", null,
                        new BigDecimal("110000"), new BigDecimal("100000"), new BigDecimal("10000"),
                        "오피스마트", null, OffsetDateTime.parse("2026-12-07T10:00:00+09:00")),
                SimTransactionResponse.class).item();

        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<String>>> futures = new ArrayList<>();

        SimTransactionRequest cancelReq = new SimTransactionRequest(
                "CANCEL", "C01", "C01-0000000002", approved.approvalNo(),
                null, null, null, null, null, null);

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return restTemplate.postForEntity("/sim/transactions", cancelReq, String.class);
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        int okCount = 0;
        int conflicts = 0;
        for (Future<ResponseEntity<String>> f : futures) {
            int code = f.get(10, TimeUnit.SECONDS).getStatusCode().value();
            if (code == 200) {
                okCount++;
            } else if (code == 409) {
                conflicts++;
            }
        }
        pool.shutdownNow();

        assertThat(okCount).isEqualTo(1);
        assertThat(conflicts).isEqualTo(threads - 1);
        assertThat(transactionMapper.countByKey("C01", approved.approvalNo(), "CANCEL")).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatesApprovalAndCancelErrorCases() {
        CardTransactionItem approved = restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000001", null,
                        new BigDecimal("10000"), null, null, "가맹점", null, null),
                SimTransactionResponse.class).item();
        // 10000 / 11 절사 = 909, 공급가 = 9091
        assertThat(approved.vatAmount()).isEqualByComparingTo("909");
        assertThat(approved.supplyAmount()).isEqualByComparingTo("9091");

        // 공급가 + 부가세 != 합계
        ResponseEntity<Map> sumMismatch = restTemplate.postForEntity("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000001", null,
                        new BigDecimal("50000"), new BigDecimal("40000"), new BigDecimal("5000"),
                        "가맹점", null, null), Map.class);
        assertThat(sumMismatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 소수 금액
        ResponseEntity<Map> fractional = restTemplate.postForEntity("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000001", null,
                        new BigDecimal("1000.5"), null, null, "가맹점", null, null), Map.class);
        assertThat(fractional.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 카드 불일치 취소
        ResponseEntity<Map> cardMismatch = restTemplate.postForEntity("/sim/transactions",
                new SimTransactionRequest("CANCEL", "C01", "C01-0000000002", approved.approvalNo(),
                        null, null, null, null, null, null), Map.class);
        assertThat(cardMismatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 부분 취소 거부
        ResponseEntity<Map> partialCancel = restTemplate.postForEntity("/sim/transactions",
                new SimTransactionRequest("CANCEL", "C01", "C01-0000000001", approved.approvalNo(),
                        new BigDecimal("1000"), null, null, null, null, null), Map.class);
        assertThat(partialCancel.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 없는 승인번호 취소
        ResponseEntity<Map> notFound = restTemplate.postForEntity("/sim/transactions",
                new SimTransactionRequest("CANCEL", "C01", "C01-0000000001", "APP99999999",
                        null, null, null, null, null, null), Map.class);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody().get("code")).isEqualTo("APPROVAL_NOT_FOUND");
    }

    @Test
    @SuppressWarnings("unchecked")
    void queriesTransactionsWithRegisteredAtRangeSevenDayLimitPaginationAndDuplicateMode() {
        OffsetDateTime before = OffsetDateTime.now(KST).minusSeconds(2);
        CardTransactionItem tx1 = restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000001", null,
                        new BigDecimal("20000"), null, null, "카페1", null, null),
                SimTransactionResponse.class).item();
        CardTransactionItem tx2 = restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C02", "C02-0000000001", null,
                        new BigDecimal("30000"), null, null, "카페2", null, null),
                SimTransactionResponse.class).item();
        OffsetDateTime after = OffsetDateTime.now(KST).plusSeconds(2);

        String fromStr = before.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String toStr = after.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String over7ToStr = before.plusDays(8).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        // 7일 초과 거부
        ResponseEntity<Map> over7 = restTemplate.getForEntity(
                "/transactions?from={from}&to={to}", Map.class, fromStr, over7ToStr);
        assertThat(over7.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 페이지네이션 (size=1)
        CardTransactionPage p1 = restTemplate.getForObject(
                "/transactions?from={from}&to={to}&page={page}&size={size}",
                CardTransactionPage.class, fromStr, toStr, 1, 1);
        assertThat(p1.totalCount()).isEqualTo(2);
        assertThat(p1.items()).hasSize(1);
        assertThat(p1.items().get(0).approvalNo()).isEqualTo(tx1.approvalNo());

        // DUPLICATE 모드: 응답만 중복(totalCount=4), DB에는 각 1건만 유지
        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("DUPLICATE", null, null), CardSimModeResponse.class);
        CardTransactionPage dupPage = restTemplate.getForObject(
                "/transactions?from={from}&to={to}&page={page}&size={size}",
                CardTransactionPage.class, fromStr, toStr, 1, 1000);
        assertThat(dupPage.totalCount()).isEqualTo(4);
        assertThat(dupPage.items()).hasSize(4);
        assertThat(transactionMapper.countByKey("C01", tx1.approvalNo(), "APPROVAL")).isEqualTo(1);
        assertThat(transactionMapper.countByKey("C02", tx2.approvalNo(), "APPROVAL")).isEqualTo(1);
    }

    @Test
    void createdTransactionsIntegrateWithWrongBillAndNormalRecovery() {
        restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000001", null,
                        new BigDecimal("100000"), null, null, "상점A", null,
                        OffsetDateTime.parse("2026-12-03T11:00:00+09:00")),
                SimTransactionResponse.class);
        restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", "C01", "C01-0000000002", null,
                        new BigDecimal("200000"), null, null, "상점B", null,
                        OffsetDateTime.parse("2026-12-04T11:00:00+09:00")),
                SimTransactionResponse.class);

        restTemplate.postForEntity("/sim/mode",
                new CardSimModeRequest("WRONG_BILL", new BigDecimal("15000"), "C01"),
                CardSimModeResponse.class);

        CardBillResponse bill1 = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        CardBillResponse bill2 = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        CardBillDetailResponse details = restTemplate.getForObject(
                "/bills/details?month=2026-12&cardCompanyCode=C01", CardBillDetailResponse.class);

        assertThat(bill1.items().get(0).billTotalAmount()).isEqualByComparingTo("315000");
        assertThat(bill2.items().get(0).billTotalAmount()).isEqualByComparingTo("315000");
        BigDecimal detailSum = details.items().stream()
                .map(CardBillDetailResponse.Item::billedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(detailSum).isEqualByComparingTo("315000");

        restTemplate.postForEntity("/sim/mode", new CardSimModeRequest("NORMAL", null, null), CardSimModeResponse.class);
        CardBillResponse normalBill = restTemplate.getForObject("/bills?month=2026-12", CardBillResponse.class);
        assertThat(normalBill.items().get(0).billTotalAmount()).isEqualByComparingTo("300000");
    }

    @Test
    void truncatesNanosecondTransactedAtToMatchPostgresPrecision() {
        OffsetDateTime nanoTime = OffsetDateTime.parse("2026-12-07T11:10:00.123456789+09:00");
        CardTransactionItem created = restTemplate.postForObject("/sim/transactions",
                new SimTransactionRequest("APPROVAL", null, "C01-0000000001", null,
                        new BigDecimal("11000"), null, null, "나노초가맹점", null, nanoTime),
                SimTransactionResponse.class).item();

        SimRecentTransactionResponse queried = restTemplate.getForObject(
                "/sim/transactions?cardRefNo=C01-0000000001&limit=5", SimRecentTransactionResponse.class);

        assertThat(created.transactedAt().getNano() % 1000).isZero();
        assertThat(created.registeredAt().getNano() % 1000).isZero();
        assertThat(queried.items()).hasSize(1);
        assertThat(queried.items().get(0).transactedAt()).isEqualTo(created.transactedAt());
        assertThat(queried.items().get(0).registeredAt()).isEqualTo(created.registeredAt());
    }
}
