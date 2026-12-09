package com.cardsettlement.budget.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.budget.dto.BudgetTransferRequest;
import com.cardsettlement.budget.service.BudgetTransferService;
import com.cardsettlement.common.idempotency.IdempotencyRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/budget-transfers")
public class BudgetTransferController {

    private final BudgetTransferService budgetTransferService;

    public BudgetTransferController(BudgetTransferService budgetTransferService) {
        this.budgetTransferService = budgetTransferService;
    }

    @PostMapping
    public ResponseEntity<?> transfer(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                      @Valid @RequestBody BudgetTransferRequest request,
                                      @AuthenticationPrincipal LoginMember loginMember) {
        IdempotencyRequest idempotencyRequest = new IdempotencyRequest(loginMember.memberId(), loginMember.loginId(),
                idempotencyKey, "POST", "/api/budget-transfers", request);
        return budgetTransferService.transfer(idempotencyRequest, request);
    }
}
