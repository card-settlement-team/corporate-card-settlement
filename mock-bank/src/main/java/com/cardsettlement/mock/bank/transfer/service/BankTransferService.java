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
                record.processedAt().withOffsetSameInstant(java.time.ZoneOffset.ofHours(9)));

        return new TransferExecutionResult(body, outcome.replayed());
    }

    /**
     * IF-BANK-002: 이체 상태 조회.
     * BANK_RECORD_DIFF 모드에서는 원본 DB를 수정하지 않고 조회 응답 금액만 차액을 반영한다.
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
        SimModeRecord mode = simModeService.currentRecord();
        return toInquiryResponse(record, mode);
    }

    /**
     * IF-BANK-003: 일자별 출금 계좌 이체 내역 조회 (v0.0.7: date, withdrawAccountNo 필수).
     */
    public com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse inquireTransfersByDate(
            String dateRaw, String withdrawAccountNo) {
        if (dateRaw == null || !dateRaw.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "date는 YYYY-MM-DD 형식이어야 합니다.");
        }
        if (withdrawAccountNo == null || withdrawAccountNo.isBlank()) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "withdrawAccountNo가 필요합니다.");
        }
        java.time.LocalDate date;
        try {
            date = java.time.LocalDate.parse(dateRaw);
        } catch (java.time.format.DateTimeParseException e) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "유효하지 않은 date 값입니다.");
        }
        java.time.ZoneOffset kst = java.time.ZoneOffset.ofHours(9);
        java.time.OffsetDateTime from = date.atStartOfDay().atOffset(kst);
        java.time.OffsetDateTime to = date.plusDays(1).atStartOfDay().atOffset(kst);

        java.util.List<BankTransferRecord> all =
                persistenceService.findByProcessedAtRange(from, to, withdrawAccountNo.trim());
        SimModeRecord mode = simModeService.currentRecord();

        java.util.List<com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.Item> items = all.stream()
                .map(r -> new com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.Item(
                        r.transferNo(),
                        resolveInquiryAmount(r, mode),
                        r.status(),
                        r.depositAccountNo(),
                        r.bankTransactionNo(),
                        r.processedAt().withOffsetSameInstant(kst)))
                .toList();
        return new com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse(date.toString(), items);
    }

    private BankTransferResponse toInquiryResponse(BankTransferRecord record, SimModeRecord mode) {
        return new BankTransferResponse(
                record.transferNo(),
                record.status(),
                resolveInquiryAmount(record, mode),
                record.bankTransactionNo(),
                record.resultCode(),
                record.resultMessage(),
                record.processedAt().withOffsetSameInstant(java.time.ZoneOffset.ofHours(9)));
    }

    private java.math.BigDecimal resolveInquiryAmount(BankTransferRecord record, SimModeRecord mode) {
        java.math.BigDecimal amount = record.amount();
        if (mode.simMode() == SimMode.BANK_RECORD_DIFF
                && mode.diffAmount() != null
                && mode.diffAmount().signum() != 0
                && "DONE".equals(record.status())) {
            boolean matchesTarget = mode.targetTransferNo() == null
                    || mode.targetTransferNo().equals(record.transferNo());
            if (matchesTarget) {
                amount = amount.add(mode.diffAmount());
                if (amount.signum() <= 0) {
                    amount = java.math.BigDecimal.ONE;
                }
            }
        }
        return amount;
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
