package com.cardsettlement.card.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.card.service.CardTransactionCollectService;

@RestController
@RequestMapping("/api/admin/card-transactions")
public class AdminCardTransactionController {

    private final CardTransactionCollectService collectService;

    public AdminCardTransactionController(CardTransactionCollectService collectService) {
        this.collectService = collectService;
    }

    @PostMapping("/collect")
    public CollectResult collect(@AuthenticationPrincipal LoginMember loginMember) {
        return collectService.collect(loginMember.loginId());
    }
}
