package com.cardsettlement.mock.bank.transfer.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.bank.common.error.BankApiException;
import com.cardsettlement.mock.bank.transfer.domain.BankTransferRecord;
import com.cardsettlement.mock.bank.transfer.domain.TransferOutcome;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;
import com.cardsettlement.mock.bank.transfer.mapper.BankTransferMapper;

/**
 * 이체 원장 저장 전용 트랜잭션 경계.
 * DELAY/NO_RESPONSE 응답 지연 전에 이 트랜잭션이 반드시 커밋되어야 상태 조회(IF-BANK-002)가 가능하다.
 */
@Service
public class TransferPersistenceService {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String STATUS_DONE = "DONE";
    private static final String RESULT_CODE_OK = "0000";
    private static final String RESULT_MESSAGE_OK = "정상 처리";

    private final BankTransferMapper mapper;
    private final Clock clock;

    @Autowired
    public TransferPersistenceService(BankTransferMapper mapper) {
        this(mapper, Clock.system(KST));
    }

    TransferPersistenceService(BankTransferMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional
    public TransferOutcome executeAndCommit(String idempotencyKey, BankTransferRequest request) {
        String requestHash = RequestHasher.hash(request);

        BankTransferRecord existing = findExisting(idempotencyKey, request.transferNo());
        if (existing != null) {
            return verifyExisting(existing, idempotencyKey, request.transferNo(), requestHash);
        }

        long seq = mapper.nextBankTransactionSeq();
        String bankTransactionNo = String.format("B%08d", seq);
        OffsetDateTime processedAt = OffsetDateTime.now(clock).withOffsetSameInstant(KST).truncatedTo(ChronoUnit.MICROS);

        BankTransferRecord candidate = new BankTransferRecord(
                null,
                request.transferNo(),
                idempotencyKey,
                requestHash,
                request.withdrawBankCode(),
                request.withdrawAccountNo(),
                request.depositBankCode(),
                request.depositAccountNo(),
                request.depositHolderName(),
                request.amount(),
                request.memo(),
                STATUS_DONE,
                bankTransactionNo,
                RESULT_CODE_OK,
                RESULT_MESSAGE_OK,
                processedAt);

        int inserted = mapper.insertIgnoreConflict(candidate);
        if (inserted == 1) {
            return new TransferOutcome(candidate, false);
        }

        // 동시 요청 충돌: PostgreSQL ON CONFLICT DO NOTHING은 선행 트랜잭션 커밋까지 대기한 뒤 0을 반환
        BankTransferRecord winner = findExisting(idempotencyKey, request.transferNo());
        if (winner == null) {
            throw new IllegalStateException("동시 이체 충돌 후 기존 이체 기록을 찾을 수 없습니다.");
        }
        return verifyExisting(winner, idempotencyKey, request.transferNo(), requestHash);
    }

    @Transactional(readOnly = true)
    public BankTransferRecord findByTransferNo(String transferNo) {
        return mapper.findByTransferNo(transferNo);
    }

    @Transactional(readOnly = true)
    public java.util.List<BankTransferRecord> findByProcessedAtRange(
            OffsetDateTime from, OffsetDateTime to, String withdrawAccountNo) {
        return mapper.findByProcessedAtRange(from, to, withdrawAccountNo);
    }

    private BankTransferRecord findExisting(String idempotencyKey, String transferNo) {
        BankTransferRecord byKey = mapper.findByIdempotencyKey(idempotencyKey);
        if (byKey != null) {
            return byKey;
        }
        return mapper.findByTransferNo(transferNo);
    }

    private TransferOutcome verifyExisting(BankTransferRecord existing,
                                           String idempotencyKey,
                                           String transferNo,
                                           String requestHash) {
        if (!existing.idempotencyKey().equals(idempotencyKey)
                || !existing.transferNo().equals(transferNo)
                || !existing.requestHash().equals(requestHash)) {
            throw new BankApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                    "같은 이체번호 또는 멱등키로 다른 내용의 요청이 이미 처리되었습니다.");
        }
        return new TransferOutcome(existing, true);
    }
}
