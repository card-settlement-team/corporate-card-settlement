package com.cardsettlement.mock.bank.transfer.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferResponse;
import com.cardsettlement.mock.bank.transfer.service.BankTransferService;
import com.cardsettlement.mock.bank.transfer.service.BankTransferService.TransferExecutionResult;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/transfers")
public class BankTransferController {

    private static final String HEADER_IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String HEADER_IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final BankTransferService transferService;

    public BankTransferController(BankTransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<BankTransferResponse> executeTransfer(
            @RequestHeader(HEADER_IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody BankTransferRequest request) {
        TransferExecutionResult result = transferService.executeTransfer(idempotencyKey, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (result.replayed()) {
            builder.header(HEADER_IDEMPOTENT_REPLAYED, "true");
        }
        return builder.body(result.response());
    }

    @GetMapping
    public ResponseEntity<com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse> inquireByDate(
            @org.springframework.web.bind.annotation.RequestParam String date,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "1") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "1000") int size) {
        return ResponseEntity.ok(transferService.inquireTransfersByDate(date, page, size));
    }

    @GetMapping("/{transferNo}")
    public ResponseEntity<BankTransferResponse> inquireTransfer(@PathVariable String transferNo) {
        return ResponseEntity.ok(transferService.inquireTransfer(transferNo));
    }
}
