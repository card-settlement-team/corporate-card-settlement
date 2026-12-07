package com.cardsettlement.card.controller;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.card.dto.MyCardTransactionResponse;
import com.cardsettlement.card.service.CardTransactionQueryService;

@RestController
@RequestMapping("/api/card-transactions")
public class CardTransactionController {

    private final CardTransactionQueryService cardTransactionQueryService;

    public CardTransactionController(CardTransactionQueryService cardTransactionQueryService) {
        this.cardTransactionQueryService = cardTransactionQueryService;
    }

    @GetMapping("/my")
    public MyCardTransactionResponse myTransactions(
            @AuthenticationPrincipal LoginMember loginMember,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean claimed,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return cardTransactionQueryService.listMyTransactions(
                loginMember.memberId(), from, to, claimed, page, size);
    }
}
