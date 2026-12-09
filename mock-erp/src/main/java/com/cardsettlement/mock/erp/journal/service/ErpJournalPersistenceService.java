package com.cardsettlement.mock.erp.journal.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.erp.common.error.ErpApiException;
import com.cardsettlement.mock.erp.journal.domain.ErpJournalRecord;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalRequest;
import com.cardsettlement.mock.erp.journal.mapper.ErpJournalMapper;

/**
 * 전표번호(entry_no) UNIQUE 제약 기반 원자적 멱등 저장 서비스.
 */
@Service
public class ErpJournalPersistenceService {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final ErpJournalMapper journalMapper;
    private final Clock clock;

    @Autowired
    public ErpJournalPersistenceService(ErpJournalMapper journalMapper) {
        this(journalMapper, Clock.system(KST));
    }

    ErpJournalPersistenceService(ErpJournalMapper journalMapper, Clock clock) {
        this.journalMapper = journalMapper;
        this.clock = clock;
    }

    public record PersistOutcome(ErpJournalRecord record, boolean replayed) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PersistOutcome tryInsertNew(ErpJournalRequest request, String payloadJson, String requestHash) {
        OffsetDateTime receivedAt = OffsetDateTime.now(clock).withOffsetSameInstant(KST).truncatedTo(ChronoUnit.MICROS);
        journalMapper.insertJournal(
                request.entryNo(),
                request.entryType(),
                request.entryDate(),
                request.accountingMonth(),
                request.originalEntryNo(),
                payloadJson,
                requestHash,
                receivedAt);
        ErpJournalRecord saved = new ErpJournalRecord(
                null,
                request.entryNo(),
                request.entryType(),
                request.entryDate(),
                request.accountingMonth(),
                request.originalEntryNo(),
                payloadJson,
                requestHash,
                1,
                receivedAt);
        return new PersistOutcome(saved, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PersistOutcome handleReplay(String entryNo, String requestHash) {
        ErpJournalRecord existing = journalMapper.findByEntryNo(entryNo);
        if (existing == null) {
            throw new ErpApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                    "중복 전표 조회에 실패했습니다: " + entryNo);
        }
        if (!existing.requestHash().trim().equals(requestHash)) {
            throw new ErpApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                    "동일한 전표번호로 다른 요청 본문이 전송되었습니다.");
        }
        journalMapper.incrementRequestCount(entryNo);
        ErpJournalRecord updated = journalMapper.findByEntryNo(entryNo);
        return new PersistOutcome(updated != null ? updated : existing, true);
    }

    public PersistOutcome saveIdempotently(ErpJournalRequest request, String payloadJson, String requestHash) {
        try {
            return tryInsertNew(request, payloadJson, requestHash);
        } catch (DuplicateKeyException dup) {
            return handleReplay(request.entryNo(), requestHash);
        }
    }
}
