package com.cardsettlement.card.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.OracleTestSupport;
import com.cardsettlement.support.TestClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class CardTransactionCollectServiceTest extends OracleTestSupport {

    private static final FakeCardCompany CARD_COMPANY = FakeCardCompany.start();
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final long FALLBACK_CARD_C01_7 = 910001L;
    private static final long FALLBACK_CARD_C02_1 = 910002L;
    private long cardC01_7;
    // 2026-12-08 10:00 (한국 시각)
    private static final Instant NOW = Instant.parse("2026-12-08T01:00:00Z");

    @DynamicPropertySource
    static void cardCompanyUrl(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", CARD_COMPANY::baseUrl);
    }

    @Autowired
    CardTransactionCollectService collectService;

    @Autowired
    TestClock clock;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @BeforeEach
    void setUp() {
        JdbcTemplate owner = ownerJdbc();
        List<Long> existingC01 = owner.queryForList(
                "SELECT card_id FROM corporate_card WHERE card_company_code = 'C01' AND card_ref_no = 'C01-0000000007'",
                Long.class);
        if (existingC01.isEmpty()) {
            owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                    + "VALUES ('T910', '카드테스트부서', 'TEST', 'TEST')");
            owner.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, "
                    + "position_name, created_by, updated_by) VALUES (910001, 'card.tester', 'x', '김직원', 'T910', '사원', 'TEST', 'TEST')");
            owner.update("INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, "
                    + "department_code, created_by, updated_by) VALUES (?, 'C01', 'C01-0000000007', '1007', 910001, 'T910', 'TEST', 'TEST')",
                    FALLBACK_CARD_C01_7);
            owner.update("INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, "
                    + "department_code, created_by, updated_by) VALUES (?, 'C02', 'C02-0000000001', '2001', 910001, 'T910', 'TEST', 'TEST')",
                    FALLBACK_CARD_C02_1);
            cardC01_7 = FALLBACK_CARD_C01_7;
        } else {
            cardC01_7 = existingC01.get(0);
        }
        owner.update("DELETE FROM card_transaction");
        CARD_COMPANY.reset();
        clock.setInstant(NOW);
    }

    @Test
    @DisplayName("승인·취소 내역을 받아 카드에 연결해 저장하고, 일시는 한국 시각으로 넣는다")
    void savesApprovalAndCancel() {
        replyItems(approval("30012345", "2026-12-01T12:31:06+09:00"), cancel("30012345", "2026-12-01T12:40:01+09:00"));

        CollectResult result = collectService.collect("TEST");

        assertThat(result.receivedCount()).isEqualTo(2);
        assertThat(result.savedCount()).isEqualTo(2);
        assertThat(result.duplicateCount()).isZero();
        Map<String, Object> row = ownerJdbc().queryForMap(
                "SELECT * FROM card_transaction WHERE approval_no = '30012345' AND transaction_type = 'APPROVAL'");
        assertThat(((Number) row.get("CARD_ID")).longValue()).isEqualTo(cardC01_7);
        assertThat((BigDecimal) row.get("TOTAL_AMOUNT")).isEqualByComparingTo("33000");
        assertThat((BigDecimal) row.get("SUPPLY_AMOUNT")).isEqualByComparingTo("30000");
        assertThat((BigDecimal) row.get("VAT_AMOUNT")).isEqualByComparingTo("3000");
        assertThat(((Timestamp) row.get("TRANSACTED_AT")).toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 31, 5));
        assertThat(((Timestamp) row.get("REGISTERED_AT")).toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 31, 6));
        assertThat(((Timestamp) row.get("RECEIVED_AT")).toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 12, 8, 10, 0));
        assertThat(row.get("CREATED_BY")).isEqualTo("TEST");
    }

    @Test
    @DisplayName("처음 수신이면 최근 7일을, 다음부터는 저장된 카드사 등록 일시 최댓값 − 5분부터 겹쳐 조회하고 겹친 내역은 중복으로 건너뛴다")
    void overlapsPreviousRangeAndSkipsDuplicates() {
        replyItems(approval("30012345", "2026-12-08T09:58:00+09:00"), cancel("30012345", "2026-12-08T09:59:00+09:00"));
        collectService.collect("TEST");

        clock.setInstant(NOW.plusSeconds(300));
        CollectResult second = collectService.collect("TEST");

        assertThat(second.savedCount()).isZero();
        assertThat(second.duplicateCount()).isEqualTo(2);
        assertThat(rowCount()).isEqualTo(2);
        List<Map<String, String>> requests = CARD_COMPANY.requests();
        assertThat(instant(requests.get(0).get("from"))).isEqualTo(instant("2026-12-01T10:00:00+09:00"));
        assertThat(instant(requests.get(0).get("to"))).isEqualTo(instant("2026-12-08T10:00:00+09:00"));
        // '+09:00'의 '+'가 인코딩되지 않았으면 모의 카드사에서 공백이 돼 일시로 읽히지 않음
        assertThat(instant(requests.get(1).get("from"))).isEqualTo(instant("2026-12-08T09:54:00+09:00"));
        assertThat(instant(requests.get(1).get("to"))).isEqualTo(instant("2026-12-08T10:05:00+09:00"));
        assertThat(second.requestedFrom().toInstant()).isEqualTo(instant("2026-12-08T09:54:00+09:00"));
    }

    @Test
    @DisplayName("한 응답에 같은 내역이 두 번 와도 1건만 저장하고, 모르는 카드·금액 오류 내역은 빼고 나머지는 저장한다")
    void skipsDuplicateUnknownCardAndInvalidAmount() {
        Map<String, Object> unknownCard = approval("30020001", "2026-12-08T09:00:00+09:00");
        unknownCard.put("cardRefNo", "C01-9999999999");
        Map<String, Object> wrongSum = approval("30020002", "2026-12-08T09:00:00+09:00");
        wrongSum.put("vatAmount", 2999);
        Map<String, Object> fraction = approval("30020003", "2026-12-08T09:00:00+09:00");
        fraction.put("totalAmount", new BigDecimal("33000.5"));
        fraction.put("supplyAmount", new BigDecimal("30000.5"));
        replyItems(approval("30020000", "2026-12-08T09:00:00+09:00"), approval("30020000", "2026-12-08T09:00:00+09:00"),
                unknownCard, wrongSum, fraction, c02Approval("40010000", "2026-12-08T09:01:00+09:00"));

        CollectResult result = collectService.collect("TEST");

        assertThat(result.receivedCount()).isEqualTo(6);
        assertThat(result.savedCount()).isEqualTo(2);
        assertThat(result.duplicateCount()).isEqualTo(1);
        assertThat(ownerJdbc().queryForList("SELECT approval_no FROM card_transaction ORDER BY approval_no", String.class))
                .containsExactly("30020000", "40010000");
    }

    @Test
    @DisplayName("여러 쪽 중 하나라도 카드사 호출이 실패하면 그 구간은 하나도 저장하지 않고, 다음 수신이 같은 구간을 다시 조회한다")
    void savesNothingWhenAnyPageFails() {
        CARD_COMPANY.reply(page -> page == 1
                ? new FakeCardCompany.Reply(200, page(2000, approval("30030000", "2026-12-08T09:00:00+09:00")))
                : new FakeCardCompany.Reply(500, "{\"code\":\"INTERNAL_ERROR\",\"message\":\"x\"}"));

        assertThatThrownBy(() -> collectService.collect("TEST"))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(500));
        assertThat(rowCount()).isZero();

        replyItems(approval("30030000", "2026-12-08T09:00:00+09:00"));
        collectService.collect("TEST");

        List<Map<String, String>> requests = CARD_COMPANY.requests();
        assertThat(requests.get(requests.size() - 1).get("from")).isEqualTo(requests.get(0).get("from"));
        assertThat(rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("마지막 수신이 7일보다 오래됐으면 7일씩 나눠 앞 구간부터 조회한다")
    void splitsLongGapIntoSevenDayRanges() {
        ownerJdbc().update("INSERT INTO card_transaction (card_transaction_id, card_company_code, approval_no, transaction_type, "
                + "card_id, transacted_at, total_amount, supply_amount, vat_amount, merchant_name, registered_at, received_at, created_by) "
                + "VALUES (seq_card_transaction.NEXTVAL, 'C01', '30040000', 'APPROVAL', ?, TIMESTAMP '2026-11-20 10:00:00', "
                + "11000, 10000, 1000, '가맹점', TIMESTAMP '2026-11-20 10:00:00', TIMESTAMP '2026-11-20 10:01:00', 'TEST')", cardC01_7);

        CollectResult result = collectService.collect("TEST");

        List<Map<String, String>> requests = CARD_COMPANY.requests();
        assertThat(requests).extracting(r -> instant(r.get("from"))).containsExactly(
                instant("2026-11-20T09:55:00+09:00"), instant("2026-11-27T09:55:00+09:00"), instant("2026-12-04T09:55:00+09:00"));
        assertThat(requests).extracting(r -> instant(r.get("to"))).containsExactly(
                instant("2026-11-27T09:55:00+09:00"), instant("2026-12-04T09:55:00+09:00"), instant("2026-12-08T10:00:00+09:00"));
        assertThat(result.requestedFrom().toInstant()).isEqualTo(instant("2026-11-20T09:55:00+09:00"));
        assertThat(result.requestedTo().toInstant()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("같은 카드 내역을 동시에 10번 수신해도 내역마다 1건만 저장된다")
    void concurrentCollectSavesOnce() throws Exception {
        replyItems(approval("30012345", "2026-12-08T09:00:00+09:00"), cancel("30012345", "2026-12-08T09:10:00+09:00"),
                c02Approval("40012345", "2026-12-08T09:20:00+09:00"));

        List<CollectResult> results = collectConcurrently(10);

        assertThat(rowCount()).isEqualTo(3);
        assertThat(results.stream().mapToInt(CollectResult::savedCount).sum()).isEqualTo(3);
        assertThat(results.stream().mapToInt(CollectResult::duplicateCount).sum()).isEqualTo(27);
    }

    @Test
    @DisplayName("(카드사, 승인번호, 구분) UNIQUE를 빼면 동시에 10번 수신한 내역이 10건씩 저장된다 (보호 장치를 뺀 경우)")
    void withoutUniqueConstraintSavesDuplicates() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        owner.execute("ALTER TABLE card_transaction DROP CONSTRAINT uk_card_transaction");
        try {
            replyItems(approval("30012345", "2026-12-08T09:00:00+09:00"), cancel("30012345", "2026-12-08T09:10:00+09:00"),
                    c02Approval("40012345", "2026-12-08T09:20:00+09:00"));

            collectConcurrently(10);

            assertThat(rowCount()).isEqualTo(30);
            assertThat(owner.queryForObject("SELECT COUNT(*) FROM card_transaction WHERE approval_no = '30012345' "
                    + "AND transaction_type = 'APPROVAL'", Integer.class)).isEqualTo(10);
        } finally {
            owner.update("DELETE FROM card_transaction");
            owner.execute("ALTER TABLE card_transaction ADD CONSTRAINT uk_card_transaction "
                    + "UNIQUE (card_company_code, approval_no, transaction_type)");
        }
    }

    @Test
    @DisplayName("관리자 즉시 수신 API는 조회 구간과 건수를 돌려주고, 카드사 호출이 실패하면 502 EXTERNAL_CALL_FAILED")
    void collectApi() throws Exception {
        Long adminMemberId = ownerJdbc().queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'admin'", Long.class);
        String adminToken = jwtTokenProvider.createToken(adminMemberId);
        replyItems(approval("30012345", "2026-12-08T09:00:00+09:00"), approval("30012345", "2026-12-08T09:00:00+09:00"));

        mockMvc.perform(post("/api/admin/card-transactions/collect")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestedFrom").value("2026-12-01T10:00:00+09:00"))
                .andExpect(jsonPath("$.requestedTo").value("2026-12-08T10:00:00+09:00"))
                .andExpect(jsonPath("$.receivedCount").value(2))
                .andExpect(jsonPath("$.savedCount").value(1))
                .andExpect(jsonPath("$.duplicateCount").value(1));

        CARD_COMPANY.reply(page -> new FakeCardCompany.Reply(503, "{\"code\":\"UNAVAILABLE\",\"message\":\"x\"}"));
        mockMvc.perform(post("/api/admin/card-transactions/collect")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EXTERNAL_CALL_FAILED"));
    }

    @Test
    @DisplayName("승인돼 전표가 있는 거래의 취소를 받으면 같은 수신에서 반대 분개를 만든다")
    void collectCreatesReversalForCanceledTransaction() {
        String createdBy = "TEST-P4-CARD";
        ApprovalFixture fixture = new ApprovalFixture(ownerJdbc(), createdBy);
        try {
            SubmittedClaim claim = fixture.submittedClaim(
                    new CardTx(LocalDateTime.of(2026, 12, 1, 12, 31, 5), 33000, 30000, 3000));
            long originalEntryId = approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId())
                    .journalEntryId();
            Map<String, Object> canceled = cancel(fixture.approvalNo(claim.cardTransactionIds().get(0)),
                    "2026-12-08T09:40:01+09:00");
            canceled.put("cardRefNo", "REF" + claim.cardId());
            replyItems(canceled);

            CollectResult result = collectService.collect(createdBy);

            assertThat(result.savedCount()).isEqualTo(1);
            Map<String, Object> reversal = ownerJdbc().queryForMap("SELECT e.entry_type, c.transaction_type "
                    + "FROM journal_entry e JOIN card_transaction c ON c.card_transaction_id = e.reversal_card_transaction_id "
                    + "WHERE e.original_entry_id = ?", originalEntryId);
            assertThat(reversal.get("ENTRY_TYPE")).isEqualTo("REVERSAL");
            assertThat(reversal.get("TRANSACTION_TYPE")).isEqualTo("CANCEL");
        } finally {
            // 다음 테스트의 card_transaction 전체 삭제가 분개 줄 FK에 걸리지 않게 이 테스트 데이터를 먼저 지움
            fixture.deleteCreatedData();
        }
    }

    private List<CollectResult> collectConcurrently(int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CollectResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return collectService.collect("TEST");
            }));
        }
        ready.await();
        start.countDown();
        List<CollectResult> results = new ArrayList<>();
        for (Future<CollectResult> future : futures) {
            results.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    private int rowCount() {
        return ownerJdbc().queryForObject("SELECT COUNT(*) FROM card_transaction", Integer.class);
    }

    private static Instant instant(String isoOffsetDateTime) {
        return OffsetDateTime.parse(isoOffsetDateTime).toInstant();
    }

    @SafeVarargs
    private static void replyItems(Map<String, Object>... items) {
        String body = page(items.length, items);
        CARD_COMPANY.reply(page -> new FakeCardCompany.Reply(200, body));
    }

    @SafeVarargs
    private static String page(long totalCount, Map<String, Object>... items) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("page", 1);
        page.put("size", 1000);
        page.put("totalCount", totalCount);
        page.put("items", List.of(items));
        try {
            return JSON.writeValueAsString(page);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // 인터페이스 정의서 IF-CARD-001 응답 예시의 값
    private static Map<String, Object> approval(String approvalNo, String registeredAt) {
        return item("C01", approvalNo, "APPROVAL", "C01-0000000007", "2026-12-01T12:31:05+09:00", registeredAt);
    }

    private static Map<String, Object> cancel(String approvalNo, String registeredAt) {
        return item("C01", approvalNo, "CANCEL", "C01-0000000007", "2026-12-01T12:40:00+09:00", registeredAt);
    }

    private static Map<String, Object> c02Approval(String approvalNo, String registeredAt) {
        return item("C02", approvalNo, "APPROVAL", "C02-0000000001", "2026-12-08T08:59:00+09:00", registeredAt);
    }

    private static Map<String, Object> item(String cardCompanyCode, String approvalNo, String type, String cardRefNo,
                                            String transactedAt, String registeredAt) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("cardCompanyCode", cardCompanyCode);
        item.put("approvalNo", approvalNo);
        item.put("transactionType", type);
        item.put("cardRefNo", cardRefNo);
        item.put("cardNoLast4", cardRefNo.substring(cardRefNo.length() - 4));
        item.put("transactedAt", transactedAt);
        item.put("totalAmount", 33000);
        item.put("supplyAmount", 30000);
        item.put("vatAmount", 3000);
        item.put("merchantName", "한식당 다온");
        item.put("merchantBusinessNo", "1234567890");
        item.put("registeredAt", registeredAt);
        return item;
    }
}
