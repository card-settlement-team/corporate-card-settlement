package com.cardsettlement.transfer.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.transfer.dto.TransferDetailResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferListResponse;
import com.cardsettlement.transfer.dto.TransferPreviewResponse;
import com.cardsettlement.transfer.service.TransferProcessingService;
import com.cardsettlement.transfer.service.TransferService;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {

    private final TransferService transferService;
    private final TransferProcessingService processingService;

    public TransferController(TransferService transferService, TransferProcessingService processingService) {
        this.transferService = transferService;
        this.processingService = processingService;
    }

    @GetMapping
    public TransferListResponse list(@RequestParam String month) {
        return transferService.list(month);
    }

    @GetMapping("/preview")
    public TransferPreviewResponse preview(@RequestParam String month) {
        return transferService.preview(month);
    }

    @GetMapping("/{transferNo}")
    public TransferDetailResponse detail(@PathVariable String transferNo) {
        return transferService.detail(transferNo);
    }

    @PostMapping("/{transferNo}/inquiry")
    public TransferItemResponse inquire(@PathVariable String transferNo,
                                        @AuthenticationPrincipal LoginMember loginMember) {
        return processingService.inquireManually(transferNo, loginMember.loginId());
    }
}
