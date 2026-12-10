package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.support.MockServerTestSupport;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.cardsettlement.transfer.service.TransferService;

/**
 * 은행 이체 대사를 실제 모의 은행(mock-bank 컨테이너)의 일자별 내역으로 증명.
 * 모의 은행은 실제 시각으로 처리일을 남겨 TestClock도 지금 시각으로 맞추고 그 날짜로 대사함.
 */
class BankTransferReconMockBankTest extends MockServerTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-MBR";

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    BankTransferReconService reconService;

    private FinanceMember finance;
    private FinanceMember approver;

    @BeforeEach
    void setUp() throws InterruptedException {
        bankNormal();
        awaitAwayFromMidnight();
        clock.setInstant(Instant.now());
        finance = fixture.financeMember();
        approver = fixture.financeMember();
    }

    @AfterEach
    void resetBank() {
        bankNormal();
    }

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            OWNER_JDBC.update("DELETE FROM recon_result WHERE recon_type = 'BANK_TRANSFER' AND created_by = ?",
                    CREATED_BY);
            new TransferFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("[11장 실제 모의 은행] 은행 기록 금액이 1원 다르면(BANK_RECORD_DIFF) 이체 대사가 AMOUNT_DIFF로 잡음. 차이는 은행 − 우리 = 1")
    void bankRecordDiffIsDetected() throws Exception {
        String transferNo = execute("2018-07", 1_000_000L);
        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");

        // 대사일은 우리 요청일. 자정 직전을 피해 시작해 은행 처리일과 같은 날
        String reconDate = LocalDate.now(clock).toString();
        ReconResultResponse matched = reconService.reconcile(reconDate, CREATED_BY);
        assertThat(item(matched, transferNo).matched()).isTrue();

        bankMode("BANK_RECORD_DIFF", null, 1L, transferNo);
        ReconResultResponse result = reconService.reconcile(reconDate, CREATED_BY);

        ReconResultResponse.Item item = item(result, transferNo);
        assertThat(result.runNo()).isEqualTo(matched.runNo() + 1);
        assertThat(item.matched()).isFalse();
        assertThat(item.mismatchReason()).isEqualTo("AMOUNT_DIFF");
        assertThat(item.expectedAmount()).isEqualByComparingTo(BigDecimal.valueOf(1_000_000L));
        assertThat(item.actualAmount()).isEqualByComparingTo(BigDecimal.valueOf(1_000_001L));
        assertThat(item.differenceAmount()).isEqualByComparingTo(BigDecimal.ONE);
        // 대사는 기록만 남기고 이체 상태를 바꾸지 않음
        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
    }

    // 같은 날 다른 테스트가 모의 은행에 남긴 이체도 함께 대사되므로 이 이체 행만 봄
    private static ReconResultResponse.Item item(ReconResultResponse result, String transferNo) {
        List<ReconResultResponse.Item> items = result.items().stream()
                .filter(i -> transferNo.equals(i.transferNo())).toList();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private String execute(String billingMonth, long amount) {
        fixture.confirmedMonth(billingMonth.replace("-", ""), Map.of("C01", amount));
        TransferRegisterRequest body = new TransferRegisterRequest(billingMonth);
        TransferRegisterResponse response = (TransferRegisterResponse) transferService.register(
                new IdempotencyRequest(finance.memberId(), finance.loginId(), UUID.randomUUID().toString(), "POST",
                        "/api/transfers", body), body).getBody();
        String transferNo = response.transfers().get(0).transferNo();
        transferService.approve(new IdempotencyRequest(approver.memberId(), approver.loginId(),
                UUID.randomUUID().toString(), "POST", "/api/transfers/" + transferNo + "/approve", null), transferNo);
        return transferNo;
    }
}
