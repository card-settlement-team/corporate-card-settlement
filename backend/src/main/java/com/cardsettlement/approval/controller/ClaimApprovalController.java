package com.cardsettlement.approval.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.dto.ClaimRejectRequest;
import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.domain.LoginMember;

@RestController
@RequestMapping("/api/claims")
public class ClaimApprovalController {

    private final ClaimApprovalService claimApprovalService;

    public ClaimApprovalController(ClaimApprovalService claimApprovalService) {
        this.claimApprovalService = claimApprovalService;
    }

    @PostMapping("/{claimId}/approve")
    public ClaimDecisionResult approve(@PathVariable long claimId,
                                       @AuthenticationPrincipal LoginMember loginMember) {
        return claimApprovalService.approve(claimId, loginMember.memberId(), loginMember.loginId());
    }

    @PostMapping("/{claimId}/reject")
    public ClaimDecisionResult reject(@PathVariable long claimId,
                                      @RequestBody(required = false) ClaimRejectRequest request,
                                      @AuthenticationPrincipal LoginMember loginMember) {
        // 본문이 없어도 서비스의 사유 검사로 보내 400 fieldErrors(reason)로 응답
        String reason = request == null ? null : request.reason();
        return claimApprovalService.reject(claimId, reason, loginMember.memberId(), loginMember.loginId());
    }
}
