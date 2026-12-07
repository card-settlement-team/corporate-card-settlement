package com.cardsettlement.mock.bank.transfer.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.cardsettlement.mock.bank.common.error.BankApiException;
import com.cardsettlement.mock.bank.sim.domain.SimMode;
import com.cardsettlement.mock.bank.sim.domain.SimModeRecord;
import com.cardsettlement.mock.bank.sim.service.SimModeService;
import com.cardsettlement.mock.bank.transfer.domain.BankTransferRecord;
import com.cardsettlement.mock.bank.transfer.domain.TransferOutcome;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferResponse;

@Service
public class BankTransferService {

    private static final Logger log = LoggerFactory.getLogger(BankTransferService.class);

    private final TransferPersistenceService persistenceService;
    private final SimModeService simModeService;

    public BankTransferService(TransferPersistenceService persistenceService, SimModeService simModeService) {
        this.persistenceService = persistenceService;
        this.simModeService = simModeService;
    }

    /**
     * IF-BANK-001: 이체 실행.
     * DB 커밋 완료 후 현재 시뮬레이션 모드(NORMAL/DELAY/NO_RESPONSE)에 따라 응답을 제어한다.
     */
    public TransferExecutionResult executeTransfer(String idempotencyKey, BankTransferRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "유효한 Idempotency-Key 헤더가 필요합니다.");
        }

        // 1. DB 저장 및 커밋 완료
        TransferOutcome outcome = persistenceService.executeAndCommit(idempotencyKey.trim(), request);

        // 2. 커밋 이후 시뮬레이션 모드 적용
        SimModeRecord modeRecord = simModeService.currentRecord();
        SimMode mode = modeRecord.simMode();

        if (mode == SimMode.DELAY) {
            log.info("DELAY mode active ({}ms) after DB commit for transferNo={}",
                    modeRecord.delayMs(), request.transferNo());
            sleepQuietly(modeRecord.delayMs());
        } else if (mode == SimMode.NO_RESPONSE) {
            log.info("NO_RESPONSE mode active ({}ms) after DB commit for transferNo={}",
                    modeRecord.delayMs(), request.transferNo());
            sleepQuietly(modeRecord.delayMs());
            throw new BankApiException(HttpStatus.GATEWAY_TIMEOUT, "NO_RESPONSE",
                    "모의 은행 무응답 모드입니다.");
        }

        BankTransferRecord record = outcome.record();
        BankTransferResponse body = new BankTransferResponse(
                record.transferNo(),
                record.status(),
                null,
                record.bankTransactionNo(),
                record.resultCode(),
                record.resultMessage(),
                record.processedAt());

        return new TransferExecutionResult(body, outcome.replayed());
    }

    /**
     * IF-BANK-002: 이체 상태 조회.
     */
    public BankTransferResponse inquireTransfer(String transferNo) {
        if (transferNo == null || transferNo.isBlank()) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "이체번호가 필요합니다.");
        }
        BankTransferRecord record = persistenceService.findByTransferNo(transferNo);
        if (record == null) {
            throw new BankApiException(HttpStatus.NOT_FOUND, "TRANSFER_NOT_FOUND",
                    "이체 내역을 찾을 수 없습니다.");
        }
        return new BankTransferResponse(
                record.transferNo(),
                record.status(),
                record.amount(),
                record.bankTransactionNo(),
                record.resultCode(),
                record.resultMessage(),
                record.processedAt());
    }

    private void sleepQuietly(int delayMs) {
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public record TransferExecutionResult(BankTransferResponse response, boolean replayed) {
    }
}
