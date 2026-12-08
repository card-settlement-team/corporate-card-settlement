package com.cardsettlement;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.card.controller.AdminCardTransactionController;
import com.cardsettlement.card.service.CardTransactionCollectService;
import com.cardsettlement.closing.controller.ClosingController;
import com.cardsettlement.closing.service.MonthlyClosingService;
import com.cardsettlement.recon.controller.ReconciliationController;
import com.cardsettlement.recon.service.BankTransferReconService;
import com.cardsettlement.recon.service.CardBillReconService;
import com.cardsettlement.transfer.controller.TransferController;
import com.cardsettlement.transfer.service.TransferProcessingService;
import com.cardsettlement.transfer.service.TransferService;

/**
 * 재무, 관리자 API가 작업자 칸에 로그인 ID를 넘기는지 봄. 토큰에서 LoginMember를 꺼내는 경로는 ClaimApprovalControllerTest가 봄.
 */
class ControllerLoginIdTest {

    private static final LoginMember FINANCE = new LoginMember(3L, "finance.lee", List.of("EMPLOYEE", "FINANCE"));
    private static final LoginMember ADMIN = new LoginMember(4L, "admin", List.of("EMPLOYEE", "ADMIN"));

    @Test
    @DisplayName("마감 시작은 요청자를 로그인 ID로 남긴다")
    void closingStart() {
        MonthlyClosingService service = mock(MonthlyClosingService.class);

        new ClosingController(service).start("2026-11", FINANCE);

        verify(service).start("2026-11", "finance.lee");
    }

    @Test
    @DisplayName("이체 수동 재조회는 요청자를 로그인 ID로 남긴다")
    void transferInquiry() {
        TransferProcessingService processing = mock(TransferProcessingService.class);

        new TransferController(mock(TransferService.class), processing).inquire("TR202611C0101", FINANCE);

        verify(processing).inquireManually("TR202611C0101", "finance.lee");
    }

    @Test
    @DisplayName("이체 대사 실행은 대사자를 로그인 ID로 남긴다")
    void bankTransferRecon() {
        BankTransferReconService recon = mock(BankTransferReconService.class);

        new ReconciliationController(mock(CardBillReconService.class), recon).reconcileBankTransfers("2026-12-10", FINANCE);

        verify(recon).reconcile("2026-12-10", "finance.lee");
    }

    @Test
    @DisplayName("카드 내역 수동 수신은 요청자를 관리자 로그인 ID로 남긴다")
    void cardCollect() {
        CardTransactionCollectService collect = mock(CardTransactionCollectService.class);

        new AdminCardTransactionController(collect).collect(ADMIN);

        verify(collect).collect("admin");
    }
}
