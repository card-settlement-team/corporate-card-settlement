package com.cardsettlement.approval.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.approval.dto.ApprovalBoxResponse;
import com.cardsettlement.approval.service.ApprovalBoxService;
import com.cardsettlement.auth.domain.LoginMember;

@RestController
@RequestMapping("/api/approvals")
public class ApprovalBoxController {

    private final ApprovalBoxService approvalBoxService;

    public ApprovalBoxController(ApprovalBoxService approvalBoxService) {
        this.approvalBoxService = approvalBoxService;
    }

    @GetMapping
    public ApprovalBoxResponse list(
            @AuthenticationPrincipal LoginMember loginMember,
            @RequestParam String box,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return approvalBoxService.list(loginMember.memberId(), box, page, size);
    }
}
