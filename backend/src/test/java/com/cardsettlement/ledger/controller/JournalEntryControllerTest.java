package com.cardsettlement.ledger.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.ledger.service.JournalReversalService;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 전표 조회 API를 실제 승인과 반대 분개로 만든 전표로 확인. 2016-04, 2016-05는 다른 테스트가 쓰지 않는 달.
 * 결의 A: 33,000원(부가세 3,000) + 5,000원(부가세 0). 결의 B: 22,000원, 5월에 전액 취소 → 반대 분개는 5월 귀속.
 * 결의 C: 차대가 맞지 않는 전표를 스키마 계정으로 직접 넣음(앱으로는 만들 수 없는 상태).
 */
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalEntryControllerTest extends OracleTestSupport {

    private static final String CREATED_BY = "TEST-LED-Q";
    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalReversalService reversalService;

    private String financeToken;
    private long entryA;
    private long entryB;
    private long reversalB;
    private long entryC;
    private long cancelTransactionB;
    private long transactionB;
    private String departmentB;

    @BeforeAll
    void createEntries() {
        LocalDateTime april = LocalDateTime.of(2016, 4, 10, 12, 0);
        SubmittedClaim claimA = fixture.submittedClaim(new CardTx(april, 33_000L, 30_000L, 3_000L),
                new CardTx(april, 5_000L, 5_000L, 0L));
        SubmittedClaim claimB = fixture.submittedClaim(new CardTx(april, 22_000L, 20_000L, 2_000L));
        approvalService.approve(claimA.claimId(), claimA.approverId(), claimA.approverLoginId());
        approvalService.approve(claimB.claimId(), claimB.approverId(), claimB.approverLoginId());
        entryA = entryIdOf(claimA.claimId(), "NORMAL");
        entryB = entryIdOf(claimB.claimId(), "NORMAL");
        transactionB = claimB.cardTransactionIds().get(0);
        departmentB = claimB.departmentCode();

        cancelTransactionB = fixture.cancel(transactionB, LocalDateTime.of(2016, 5, 3, 9, 0));
        reversalService.reversePendingCancels(CREATED_BY);
        reversalB = entryIdOf(claimB.claimId(), "REVERSAL");

        SubmittedClaim claimC = fixture.submittedClaim(new CardTx(april, 10_000L, 10_000L, 0L));
        entryC = insertUnbalancedEntry(claimC);

        Long financeMemberId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        financeToken = jwtTokenProvider.createToken(financeMemberId);
    }

    @AfterAll
    void deleteCreatedData() {
        try {
            fixture.deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("귀속월 목록은 분개 줄에서 다시 더한 차대 합계를 주고, 차대가 다른 전표는 balanced=false로 드러난다")
    void listShowsLineTotals() throws Exception {
        mockMvc.perform(finance(get("/api/journal-entries").param("month", "2016-04")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalCount").value(3))
                // 전표일 내림차순, 같은 날은 전표 ID 내림차순. C는 4월 30일로 넣어 마지막
                .andExpect(jsonPath("$.items[*].journalEntryId").value(contains((int) entryB, (int) entryA, (int) entryC)))
                .andExpect(jsonPath("$.items[1].accountingMonth").value("2016-04"))
                .andExpect(jsonPath("$.items[1].entryType").value("NORMAL"))
                .andExpect(jsonPath("$.items[1].debitTotal").value(38_000))
                .andExpect(jsonPath("$.items[1].creditTotal").value(38_000))
                .andExpect(jsonPath("$.items[1].balanced").value(true))
                .andExpect(jsonPath("$.items[1].originalEntryId").isEmpty())
                .andExpect(jsonPath("$.items[1].reversalEntryIds").value(empty()))
                .andExpect(jsonPath("$.items[2].debitTotal").value(10_000))
                .andExpect(jsonPath("$.items[2].creditTotal").value(9_000))
                .andExpect(jsonPath("$.items[2].balanced").value(false));
    }

    @Test
    @DisplayName("다음 달로 들어간 반대 분개도 원 전표의 reversalEntryIds에 나오고, 반대 분개는 originalEntryId로 원 전표를 가리킨다")
    void reversalLinkedAcrossMonths() throws Exception {
        mockMvc.perform(finance(get("/api/journal-entries").param("month", "2016-04")))
                .andExpect(jsonPath("$.items[0].journalEntryId").value(entryB))
                .andExpect(jsonPath("$.items[0].reversalEntryIds").value(contains((int) reversalB)));

        mockMvc.perform(finance(get("/api/journal-entries").param("month", "2016-05")))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].journalEntryId").value(reversalB))
                .andExpect(jsonPath("$.items[0].entryType").value("REVERSAL"))
                .andExpect(jsonPath("$.items[0].accountingMonth").value("2016-05"))
                .andExpect(jsonPath("$.items[0].originalEntryId").value(entryB))
                .andExpect(jsonPath("$.items[0].debitTotal").value(22_000))
                .andExpect(jsonPath("$.items[0].creditTotal").value(22_000));
    }

    @Test
    @DisplayName("entryType으로 거르고, page와 size로 자르며 totalCount는 조건에 맞는 전체 건수다")
    void filterAndPaging() throws Exception {
        mockMvc.perform(finance(get("/api/journal-entries").param("month", "2016-05").param("entryType", "NORMAL")))
                .andExpect(jsonPath("$.totalCount").value(0))
                .andExpect(jsonPath("$.items").value(empty()));

        mockMvc.perform(finance(get("/api/journal-entries").param("month", "2016-04")
                        .param("page", "2").param("size", "2")))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.items[*].journalEntryId").value(contains((int) entryC)));
    }

    @Test
    @DisplayName("상세는 분개 줄을 줄 번호 순으로 계정명, 카드사명과 함께 주고 반대 분개와 서로 연결된다")
    void detailWithLines() throws Exception {
        mockMvc.perform(finance(get("/api/journal-entries/{id}", entryB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryNo").isNotEmpty())
                .andExpect(jsonPath("$.claimId").isNumber())
                .andExpect(jsonPath("$.reversalCardTransactionId").isEmpty())
                .andExpect(jsonPath("$.reversalEntryIds").value(contains((int) reversalB)))
                .andExpect(jsonPath("$.debitTotal").value(22_000))
                .andExpect(jsonPath("$.balanced").value(true))
                .andExpect(jsonPath("$.lines[*].lineNo").value(contains(1, 2, 3)))
                .andExpect(jsonPath("$.lines[*].accountCode").value(contains("811", "135", "253")))
                .andExpect(jsonPath("$.lines[*].accountName").value(contains("복리후생비", "부가세대급금", "미지급금")))
                .andExpect(jsonPath("$.lines[*].debitCredit").value(contains("D", "D", "C")))
                .andExpect(jsonPath("$.lines[*].amount").value(contains(20_000, 2_000, 22_000)))
                .andExpect(jsonPath("$.lines[0].departmentCode").value(departmentB))
                .andExpect(jsonPath("$.lines[0].cardCompanyCode").value("C01"))
                .andExpect(jsonPath("$.lines[0].cardCompanyName").value("모의카드사 A"))
                .andExpect(jsonPath("$.lines[0].cardTransactionId").value(transactionB));

        mockMvc.perform(finance(get("/api/journal-entries/{id}", reversalB)))
                .andExpect(jsonPath("$.entryType").value("REVERSAL"))
                .andExpect(jsonPath("$.originalEntryId").value(entryB))
                .andExpect(jsonPath("$.reversalCardTransactionId").value(cancelTransactionB))
                .andExpect(jsonPath("$.reversalEntryIds").value(empty()))
                .andExpect(jsonPath("$.lines[*].debitCredit").value(contains("C", "C", "D")))
                .andExpect(jsonPath("$.lines[*].amount").value(contains(20_000, 2_000, 22_000)))
                .andExpect(jsonPath("$.lines[0].cardCompanyName").value("모의카드사 A"));
    }

    @Test
    @DisplayName("없는 전표는 404 JOURNAL_ENTRY_NOT_FOUND")
    void notFound() throws Exception {
        mockMvc.perform(finance(get("/api/journal-entries/{id}", 999_999_999L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("JOURNAL_ENTRY_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("전표를 찾을 수 없습니다."));
    }

    @Test
    @DisplayName("귀속월 누락과 형식 오류, 없는 전표 구분, 범위 밖 page와 size는 400이고 fieldErrors.field로 칸을 알려 준다")
    void rejectsInvalidQuery() throws Exception {
        expectFieldError(get("/api/journal-entries"), "month");
        expectFieldError(get("/api/journal-entries").param("month", "2016-13"), "month");
        expectFieldError(get("/api/journal-entries").param("month", "2016-04").param("entryType", "CANCEL"), "entryType");
        expectFieldError(get("/api/journal-entries").param("month", "2016-04").param("page", "0"), "page");
        expectFieldError(get("/api/journal-entries").param("month", "2016-04").param("size", "101"), "size");
        expectFieldError(get("/api/journal-entries/{id}", "abc"), "journalEntryId");
    }

    @Test
    @DisplayName("재무 권한이 없으면 403")
    void employeeForbidden() throws Exception {
        Long employeeId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'lee.employee'", Long.class);
        mockMvc.perform(get("/api/journal-entries").param("month", "2016-04")
                        .header("Authorization", "Bearer " + jwtTokenProvider.createToken(employeeId)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("지원하지 않는 메서드는 500이 아니라 405 METHOD_NOT_ALLOWED이고 Allow 헤더로 쓸 수 있는 메서드를 알려 준다")
    void methodNotAllowed() throws Exception {
        mockMvc.perform(finance(delete("/api/journal-entries/{id}", entryA)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value("지원하지 않는 요청 방식입니다."))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(finance(post("/api/journal-entries")))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"));
    }

    @Test
    @DisplayName("멱등키가 필요한 API에 다른 메서드로 보내면 405로 끝나고 멱등 기록을 남기지 않는다")
    void methodNotAllowedLeavesNoIdempotencyRecord() throws Exception {
        int before = countIdempotencyRecords();

        mockMvc.perform(finance(put("/api/transfers/{transferNo}/approve", "TR-NONE"))
                        .header("Idempotency-Key", "0b8c5b8e-0000-4000-8000-000000000405"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));

        assertThat(countIdempotencyRecords()).isEqualTo(before);
    }

    private MockHttpServletRequestBuilder finance(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + financeToken);
    }

    private void expectFieldError(MockHttpServletRequestBuilder request, String field) throws Exception {
        mockMvc.perform(finance(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(field));
    }

    private long entryIdOf(long claimId, String entryType) {
        return OWNER_JDBC.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE source_claim_id = ? "
                + "AND entry_type = ?", Long.class, claimId, entryType);
    }

    // 차변 10,000, 대변 9,000. 앱은 저장 전에 막으므로 스키마 계정으로 직접 넣음
    private long insertUnbalancedEntry(SubmittedClaim claim) {
        long entryId = OWNER_JDBC.queryForObject("SELECT seq_journal_entry.NEXTVAL FROM DUAL", Long.class);
        OWNER_JDBC.update("INSERT INTO journal_entry (journal_entry_id, entry_no, entry_type, entry_date, accounting_month, "
                + "source_claim_id, created_by) VALUES (?, ?, 'NORMAL', DATE '2016-04-30', '201604', ?, ?)",
                entryId, "JETEST" + entryId, claim.claimId(), CREATED_BY);
        long transactionId = claim.cardTransactionIds().get(0);
        OWNER_JDBC.update("INSERT INTO journal_line (journal_line_id, journal_entry_id, line_no, account_code, "
                + "debit_credit_type, amount, department_code, card_company_code, card_transaction_id, created_by) "
                + "VALUES (seq_journal_line.NEXTVAL, ?, 1, '811', 'D', 10000, ?, 'C01', ?, ?)",
                entryId, claim.departmentCode(), transactionId, CREATED_BY);
        OWNER_JDBC.update("INSERT INTO journal_line (journal_line_id, journal_entry_id, line_no, account_code, "
                + "debit_credit_type, amount, department_code, card_company_code, card_transaction_id, created_by) "
                + "VALUES (seq_journal_line.NEXTVAL, ?, 2, '253', 'C', 9000, ?, 'C01', ?, ?)",
                entryId, claim.departmentCode(), transactionId, CREATED_BY);
        return entryId;
    }

    private int countIdempotencyRecords() {
        return OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM idempotency_record", Integer.class);
    }
}
