package com.cardsettlement.mock.erp.journal.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.erp.common.error.ErpApiException;
import com.cardsettlement.mock.erp.journal.domain.ErpJournalRecord;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalRequest;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalResponse;
import com.cardsettlement.mock.erp.journal.dto.SimErpJournalListResponse;
import com.cardsettlement.mock.erp.journal.mapper.ErpJournalMapper;
import com.cardsettlement.mock.erp.sim.domain.ErpSimMode;
import com.cardsettlement.mock.erp.sim.service.ErpSimModeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class ErpJournalService {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final ErpJournalPersistenceService persistenceService;
    private final ErpJournalMapper journalMapper;
    private final ErpSimModeService simModeService;
    private final ObjectMapper objectMapper;

    public ErpJournalService(
            ErpJournalPersistenceService persistenceService,
            ErpJournalMapper journalMapper,
            ErpSimModeService simModeService,
            ObjectMapper objectMapper) {
        this.persistenceService = persistenceService;
        this.journalMapper = journalMapper;
        this.simModeService = simModeService;
        this.objectMapper = objectMapper;
    }

    public record ReceiveResult(ErpJournalResponse response, boolean replayed) {
    }

    public ReceiveResult receiveJournal(String idempotencyKey, ErpJournalRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ErpApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "Idempotency-Key 헤더는 필수입니다.");
        }
        if (!idempotencyKey.trim().equals(request.entryNo())) {
            throw new ErpApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "Idempotency-Key는 요청 본문의 entryNo와 일치해야 합니다.");
        }

        if (simModeService.getCurrentRecord().simMode() == ErpSimMode.FAILURE) {
            throw new ErpApiException(HttpStatus.SERVICE_UNAVAILABLE, "ERP_UNAVAILABLE",
                    "모의 ERP 서버가 일시 장애(FAILURE) 모드입니다.");
        }

        String payloadJson = serializePayload(request);
        String requestHash = sha256Hex(payloadJson);

        ErpJournalPersistenceService.PersistOutcome outcome;
        try {
            outcome = persistenceService.tryInsertNew(request, payloadJson, requestHash);
        } catch (DuplicateKeyException dup) {
            outcome = persistenceService.handleReplay(request.entryNo(), requestHash);
        }
        ErpJournalRecord record = outcome.record();
        ErpJournalResponse response = new ErpJournalResponse(
                record.entryNo(),
                record.receivedAt().withOffsetSameInstant(KST));
        return new ReceiveResult(response, outcome.replayed());
    }

    @Transactional(readOnly = true)
    public SimErpJournalListResponse listJournalsForSim(String entryNo) {
        String filter = (entryNo == null || entryNo.isBlank()) ? null : entryNo.trim();
        List<SimErpJournalListResponse.Item> items = journalMapper.findAllForSim(filter).stream()
                .map(r -> new SimErpJournalListResponse.Item(
                        r.entryNo(),
                        r.entryType(),
                        r.receivedAt().withOffsetSameInstant(KST),
                        r.requestCount()))
                .toList();
        return new SimErpJournalListResponse(items);
    }

    private String serializePayload(ErpJournalRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JsonProcessingException ex) {
            throw new ErpApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                    "전표 요청 직렬화에 실패했습니다.");
        }
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
