package com.cardsettlement.transfer.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.transfer.dto.TransferDetailResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferListResponse;
import com.cardsettlement.transfer.dto.TransferPreviewResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.service.TransferProcessingService;
import com.cardsettlement.transfer.service.TransferService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {

    private final TransferService transferService;
    private final TransferProcessingService processingService;

    public TransferController(TransferService transferService, TransferProcessingService processingService) {
        this.transferService = transferService;
        this.processingService = processingService;
    }

    @PostMapping
    public ResponseEntity<?> register(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                      @Valid @RequestBody TransferRegisterRequest request,
                                      @AuthenticationPrincipal LoginMember loginMember) {
        // 멱등 기록은 사용자별. 같은 키라도 다른 사용자 요청과 섞이지 않음
        IdempotencyRequest idempotencyRequest = new IdempotencyRequest(loginMember.memberId(), loginMember.loginId(),
                idempotencyKey, "POST", "/api/transfers", request);
        return transferService.register(idempotencyRequest, request);
    }

    @PostMapping("/{transferNo}/approve")
    public ResponseEntity<?> approve(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                     @PathVariable String transferNo,
                                     @AuthenticationPrincipal LoginMember loginMember) {
        IdempotencyRequest idempotencyRequest = new IdempotencyRequest(loginMember.memberId(), loginMember.loginId(),
                idempotencyKey, "POST", "/api/transfers/" + transferNo + "/approve", null);
        return transferService.approve(idempotencyRequest, transferNo);
    }

    @GetMapping
    public TransferListResponse list(@RequestParam String month, @AuthenticationPrincipal LoginMember loginMember) {
        return transferService.list(month, loginMember.loginId());
    }

    @GetMapping("/preview")
    public TransferPreviewResponse preview(@RequestParam String month) {
        return transferService.preview(month);
    }

    @GetMapping("/{transferNo}")
    public TransferDetailResponse detail(@PathVariable String transferNo,
                                         @AuthenticationPrincipal LoginMember loginMember) {
        return transferService.detail(transferNo, loginMember.loginId());
    }

    @PostMapping("/{transferNo}/inquiry")
    public TransferItemResponse inquire(@PathVariable String transferNo,
                                        @AuthenticationPrincipal LoginMember loginMember) {
        return processingService.inquireManually(transferNo, loginMember.loginId());
    }
}
