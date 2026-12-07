package com.cardsettlement.closing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.closing.dto.AllocationResultResponse;
import com.cardsettlement.closing.dto.AllocationResultResponse.DepartmentSummary;
import com.cardsettlement.closing.dto.AllocationResultResponse.Item;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.FakeCardBillServer;
import com.cardsettlement.support.OracleTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 실제로 마감을 돌려 배부 결과를 만든 뒤 조회. 2017-05는 다른 테스트가 쓰지 않는 달.
 * 결의 A 공급가 10,001원을 70/30으로 → 7,001(끝전 1원 포함)과 3,000. 결의 B 5,000원은 1부서 100%.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AllocationResultQueryTest extends OracleTestSupport {

    private static final String MONTH = "2017-05";
    private static final String CREATED_BY = "TEST-ALLOC-Q";
    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final FakeCardBillServer CARD_COMPANY = FakeCardBillServer.start(ownerJdbc());

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MonthlyClosingService closingService;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JobExplorer jobExplorer;

    @Autowired
    ObjectMapper objectMapper;

    private String dept1;
    private String dept2;
    private long entryA;
    private long entryB;

    @DynamicPropertySource
    static void cardCompanyUrl(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", CARD_COMPANY::baseUrl);
    }

    @BeforeAll
    void closeMonth() throws InterruptedException {
        LocalDateTime at = LocalDateTime.of(2017, 5, 10, 12, 0);
        SubmittedClaim claimA = fixture.submittedClaim(new CardTx(at, 11_001L, 10_001L, 1_000L));
        SubmittedClaim claimB = fixture.submittedClaim(new CardTx(at, 5_500L, 5_000L, 500L));
        dept1 = claimA.departmentCode();
        dept2 = fixture.newDepartment();
        Map<String, Integer> split = new LinkedHashMap<>();
        split.put(dept1, 70);
        split.put(dept2, 30);
        fixture.allocate(claimA.claimId(), split);
        fixture.allocate(claimB.claimId(), Map.of(dept1, 100));
        approvalService.approve(claimA.claimId(), claimA.approverId(), claimA.approverLoginId());
        approvalService.approve(claimB.claimId(), claimB.approverId(), claimB.approverLoginId());
        entryA = entryIdOf(claimA);
        entryB = entryIdOf(claimB);

        long runId = closingService.start(MONTH, "TEST").latestRun().closingRunId();
        awaitJob(runId);
        assertThat(closingService.status(MONTH).status()).isEqualTo("CONFIRMED");
    }

    @AfterAll
    void deleteCreatedData() {
        try {
            String runs = "SELECT closing_run_id FROM closing_run WHERE closing_month = '201705'";
            OWNER_JDBC.update("DELETE FROM recon_result WHERE closing_run_id IN (" + runs + ")");
            OWNER_JDBC.update("DELETE FROM card_bill WHERE closing_run_id IN (" + runs + ")");
            OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_month = '201705'");
            OWNER_JDBC.update("DELETE FROM closing_run WHERE closing_month = '201705'");
            fixture.deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("부서별 합계와 전표 수, 전체 합계는 끝전까지 더해 원 금액과 같다")
    void summaryPerDepartment() {
        AllocationResultResponse result = closingService.allocations(MONTH, null, 1, 20);

        assertThat(result.summary()).extracting(DepartmentSummary::departmentCode, s -> s.allocatedAmount().longValue(),
                        DepartmentSummary::entryCount)
                .containsExactlyInAnyOrder(tuple(dept1, 12_001L, 2), tuple(dept2, 3_000L, 1));
        assertThat(result.summary()).allSatisfy(s -> assertThat(s.departmentName()).isNotBlank());
        assertThat(result.totalAllocatedAmount()).isEqualByComparingTo(new BigDecimal("15001"));
        assertThat(result.totalCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("전표별 배부는 전표, 부서 순이고 끝전을 더한 부서에 remainder가 표시된다")
    void itemsOrderedWithRemainder() {
        AllocationResultResponse result = closingService.allocations(MONTH, null, 1, 20);

        assertThat(result.items()).extracting(Item::journalEntryId, Item::departmentCode, Item::rate,
                        i -> i.baseAmount().longValue(), i -> i.allocatedAmount().longValue(), Item::remainder)
                // 같은 전표 안에서는 부서 코드 순. 픽스처 부서 코드가 dept2(A..) < dept1(P..)
                .containsExactly(
                        tuple(entryA, dept2, 30, 10_001L, 3_000L, false),
                        tuple(entryA, dept1, 70, 10_001L, 7_001L, true),
                        tuple(entryB, dept1, 100, 5_000L, 5_000L, false));
        assertThat(result.items()).allSatisfy(i -> assertThat(i.entryNo()).startsWith("JE"));
    }

    @Test
    @DisplayName("페이지를 나누면 다음 페이지는 앞 페이지 다음 행부터 준다")
    void paging() {
        AllocationResultResponse first = closingService.allocations(MONTH, null, 1, 2);
        AllocationResultResponse second = closingService.allocations(MONTH, null, 2, 2);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).extracting(Item::journalEntryId).containsExactly(entryB);
        assertThat(second.page()).isEqualTo(2);
        assertThat(second.size()).isEqualTo(2);
        assertThat(second.totalCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("부서를 주면 전표별 배부만 그 부서로 좁히고 부서별 합계는 전체를 그대로 준다")
    void filterByDepartment() {
        AllocationResultResponse result = closingService.allocations(MONTH, dept2, 1, 20);

        assertThat(result.items()).extracting(Item::journalEntryId, Item::departmentCode).containsExactly(tuple(entryA, dept2));
        assertThat(result.totalCount()).isEqualTo(1);
        assertThat(result.summary()).hasSize(2);
        assertThat(result.totalAllocatedAmount()).isEqualByComparingTo(new BigDecimal("15001"));
    }

    @Test
    @DisplayName("마감하지 않은 달은 빈 결과와 합계 0")
    void emptyMonth() {
        AllocationResultResponse result = closingService.allocations("2017-04", null, 1, 20);

        assertThat(result.summary()).isEmpty();
        assertThat(result.items()).isEmpty();
        assertThat(result.totalCount()).isZero();
        assertThat(result.totalAllocatedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("마감월 형식, page, size가 틀리면 400 INVALID_REQUEST와 그 칸 이름")
    void rejectsInvalidRequest() {
        assertInvalid(() -> closingService.allocations("2017-13", null, 1, 20), "month");
        assertInvalid(() -> closingService.allocations(MONTH, null, 0, 20), "page");
        assertInvalid(() -> closingService.allocations(MONTH, null, 1, 0), "size");
        assertInvalid(() -> closingService.allocations(MONTH, null, 1, 101), "size");
    }

    @Test
    @DisplayName("응답 JSON 이름이 API 명세서와 같다")
    void jsonFieldNames() throws Exception {
        String json = objectMapper.writeValueAsString(closingService.allocations(MONTH, dept2, 1, 20));

        assertThat(json).contains("\"summary\":[", "\"departmentName\":", "\"entryCount\":1", "\"totalAllocatedAmount\":15001",
                "\"page\":1", "\"size\":20", "\"totalCount\":1", "\"journalEntryId\":" + entryA, "\"entryNo\":\"JE",
                "\"baseAmount\":10001", "\"rate\":30", "\"allocatedAmount\":3000", "\"remainder\":false");
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
            assertThat(e.getFieldErrors()).extracting(f -> f.field()).containsExactly(field);
        });
    }

    private long entryIdOf(SubmittedClaim claim) {
        return OWNER_JDBC.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE source_claim_id = ? "
                + "AND entry_type = 'NORMAL'", Long.class, claim.claimId());
    }

    private void awaitJob(long runId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            Long jobExecutionId = OWNER_JDBC.queryForObject(
                    "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
            if (jobExecutionId != null) {
                JobExecution execution = jobExplorer.getJobExecution(jobExecutionId);
                if (execution != null && !execution.isRunning()) {
                    return;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("마감 배치가 60초 안에 끝나지 않음 closingRunId=" + runId);
    }
}
