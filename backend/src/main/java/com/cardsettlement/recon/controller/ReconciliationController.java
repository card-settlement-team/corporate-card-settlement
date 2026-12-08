package com.cardsettlement.recon.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.recon.service.BankTransferReconService;
import com.cardsettlement.recon.service.CardBillReconService;

@RestController
@RequestMapping("/api/reconciliations")
public class ReconciliationController {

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
    public ReconResultResponse reconcileBankTransfers(@RequestParam String date,
                                                      @AuthenticationPrincipal LoginMember loginMember) {
        return bankTransferReconService.reconcile(date, loginMember.loginId());
    }

    @GetMapping("/bank-transfers")
    public ReconResultResponse bankTransfers(@RequestParam String date, @RequestParam(required = false) Integer runNo) {
        return bankTransferReconService.result(date, runNo);
    }
}
