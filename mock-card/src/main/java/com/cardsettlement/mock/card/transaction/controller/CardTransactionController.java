package com.cardsettlement.mock.card.transaction.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.card.transaction.dto.CardTransactionPage;
import com.cardsettlement.mock.card.transaction.service.CardTransactionService;

@RestController
@RequestMapping("/transactions")
public class CardTransactionController {

    private final CardTransactionService transactionService;

    public CardTransactionController(CardTransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @GetMapping
    public CardTransactionPage getTransactions(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "1000") int size) {
        return transactionService.getTransactions(from, to, page, size);
    }
}
