package com.cardsettlement.account.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.account.dto.AccountCodeListResponse;
import com.cardsettlement.account.service.AccountCodeService;

@RestController
@RequestMapping("/api/account-codes")
public class AccountCodeController {

    private final AccountCodeService accountCodeService;

    public AccountCodeController(AccountCodeService accountCodeService) {
        this.accountCodeService = accountCodeService;
    }

    @GetMapping
    public AccountCodeListResponse list(@RequestParam(required = false) String type) {
        return accountCodeService.listActiveAccountCodes(type);
    }
}
