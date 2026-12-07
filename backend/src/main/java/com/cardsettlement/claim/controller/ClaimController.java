package com.cardsettlement.claim.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.claim.dto.ApproverPreviewResponse;
import com.cardsettlement.claim.dto.ClaimDetailResponse;
import com.cardsettlement.claim.dto.ClaimSaveRequest;
import com.cardsettlement.claim.dto.MyClaimListResponse;
import com.cardsettlement.claim.service.ClaimService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimService claimService;

    public ClaimController(ClaimService claimService) {
        this.claimService = claimService;
    }

    @PostMapping
    public ResponseEntity<?> create(
            @AuthenticationPrincipal LoginMember loginMember,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ClaimSaveRequest request) {
        return claimService.create(loginMember.memberId(), loginMember.loginId(), idempotencyKey, request);
    }

    @PutMapping("/{claimId}")
    public ClaimDetailResponse update(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long claimId,
            @Valid @RequestBody ClaimSaveRequest request) {
        return claimService.update(claimId, loginMember.memberId(), loginMember.loginId(), request);
    }

    @PostMapping("/{claimId}/submit")
    public ResponseEntity<?> submit(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long claimId,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return claimService.submit(claimId, loginMember.memberId(), loginMember.loginId(), idempotencyKey);
    }

    @DeleteMapping("/{claimId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long claimId) {
        claimService.delete(claimId, loginMember.memberId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/my")
    public MyClaimListResponse myClaims(
            @AuthenticationPrincipal LoginMember loginMember,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return claimService.listMyClaims(loginMember.memberId(), status, page, size);
    }

    @GetMapping("/approver-preview")
    public ApproverPreviewResponse approverPreview(@AuthenticationPrincipal LoginMember loginMember) {
        return claimService.previewApprover(loginMember.memberId());
    }

    @GetMapping("/{claimId}")
    public ClaimDetailResponse detail(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long claimId) {
        boolean isFinance = loginMember.roles().contains("FINANCE");
        return claimService.detail(claimId, loginMember.memberId(), isFinance);
    }
}
