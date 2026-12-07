package com.cardsettlement.mock.card.transaction.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.card.transaction.dto.CardTransactionItem;
import com.cardsettlement.mock.card.transaction.dto.SimCardListResponse;
import com.cardsettlement.mock.card.transaction.dto.SimRecentTransactionResponse;
import com.cardsettlement.mock.card.transaction.dto.SimTransactionRequest;
import com.cardsettlement.mock.card.transaction.service.CardTransactionService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sim")
public class SimCardController {

    private final CardTransactionService transactionService;

    public SimCardController(CardTransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @PostMapping("/transactions")
    public ResponseEntity<com.cardsettlement.mock.card.transaction.dto.SimTransactionResponse> createTransaction(
            @Valid @RequestBody SimTransactionRequest request) {
        return ResponseEntity.ok(new com.cardsettlement.mock.card.transaction.dto.SimTransactionResponse(
                transactionService.createTransaction(request)));
    }

    @GetMapping("/cards")
    public SimCardListResponse getCards(@RequestParam(required = false) String cardCompanyCode) {
        return transactionService.getCards(cardCompanyCode);
    }

    @GetMapping("/transactions")
    public SimRecentTransactionResponse getRecentTransactions(
            @RequestParam(required = false) String cardCompanyCode,
            @RequestParam(required = false) String cardRefNo,
            @RequestParam(defaultValue = "20") int limit) {
        return transactionService.getRecentUncanceledApprovals(cardCompanyCode, cardRefNo, limit);
    }
}
