package com.cardsettlement.recon.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.recon.service.BankTransferReconService;
import com.cardsettlement.recon.service.CardBillReconService;

@RestController
@RequestMapping("/api/reconciliations")
public class ReconciliationController {

    // 로그인 기능이 붙으면 재무 로그인 ID로 바꿈
    private static final String RECONCILED_BY = "SYSTEM";

    private final CardBillReconService cardBillReconService;
    private final BankTransferReconService bankTransferReconService;

    public ReconciliationController(CardBillReconService cardBillReconService,
                                    BankTransferReconService bankTransferReconService) {
        this.cardBillReconService = cardBillReconService;
        this.bankTransferReconService = bankTransferReconService;
    }

    @GetMapping("/card-bills")
    public ReconResultResponse cardBills(@RequestParam String month, @RequestParam(required = false) Integer runNo) {
        return cardBillReconService.result(month, runNo);
    }

    @PostMapping("/bank-transfers")
    public ReconResultResponse reconcileBankTransfers(@RequestParam String date) {
        return bankTransferReconService.reconcile(date, RECONCILED_BY);
    }

    @GetMapping("/bank-transfers")
    public ReconResultResponse bankTransfers(@RequestParam String date, @RequestParam(required = false) Integer runNo) {
        return bankTransferReconService.result(date, runNo);
    }
}
