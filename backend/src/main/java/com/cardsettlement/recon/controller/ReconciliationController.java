package com.cardsettlement.recon.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.recon.service.CardBillReconService;

@RestController
@RequestMapping("/api/reconciliations")
public class ReconciliationController {

    private final CardBillReconService cardBillReconService;

    public ReconciliationController(CardBillReconService cardBillReconService) {
        this.cardBillReconService = cardBillReconService;
    }

    @GetMapping("/card-bills")
    public ReconResultResponse cardBills(@RequestParam String month, @RequestParam(required = false) Integer runNo) {
        return cardBillReconService.result(month, runNo);
    }
}
