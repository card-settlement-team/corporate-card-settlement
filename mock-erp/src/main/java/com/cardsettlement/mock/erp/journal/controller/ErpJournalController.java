package com.cardsettlement.mock.erp.journal.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.erp.journal.dto.ErpJournalRequest;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalResponse;
import com.cardsettlement.mock.erp.journal.service.ErpJournalService;

import jakarta.validation.Valid;

/**
 * IF-ERP-001: 확정 전표 전송 수신 엔드포인트.
 */
@RestController
@RequestMapping("/journals")
public class ErpJournalController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";

    private final ErpJournalService journalService;

    public ErpJournalController(ErpJournalService journalService) {
        this.journalService = journalService;
    }

    @PostMapping
    public ResponseEntity<ErpJournalResponse> receive(
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody ErpJournalRequest request) {
        ErpJournalService.ReceiveResult result = journalService.receiveJournal(idempotencyKey, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (result.replayed()) {
            builder.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return builder.body(result.response());
    }
}
