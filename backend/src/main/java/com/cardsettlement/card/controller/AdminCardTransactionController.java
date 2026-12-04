package com.cardsettlement.card.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.card.service.CardTransactionCollectService;

@RestController
@RequestMapping("/api/admin/card-transactions")
public class AdminCardTransactionController {

    // 로그인 기능이 붙으면 관리자 로그인 ID로 바꿈
    private static final String REQUESTED_BY = "SYSTEM";

    private final CardTransactionCollectService collectService;

    public AdminCardTransactionController(CardTransactionCollectService collectService) {
        this.collectService = collectService;
    }

    @PostMapping("/collect")
    public CollectResult collect() {
        return collectService.collect(REQUESTED_BY);
    }
}
