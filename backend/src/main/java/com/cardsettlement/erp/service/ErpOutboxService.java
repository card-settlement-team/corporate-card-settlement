package com.cardsettlement.erp.service;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.erp.domain.OutboxMessage;
import com.cardsettlement.erp.dto.ErpJournalRequest;
import com.cardsettlement.erp.dto.ErpOutboxListResponse;
import com.cardsettlement.erp.mapper.OutboxMessageMapper;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.JournalLine;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ERP 전송 아웃박스. 전표를 만드는 트랜잭션 안에서 보낼 행을 넣고, 재무 화면에 전송 현황을 보여 줌.
 */
@Service
public class ErpOutboxService {

    private static final DateTimeFormatter DB_MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final Set<String> STATUSES = Set.of(OutboxMessage.PENDING, OutboxMessage.SENT, OutboxMessage.RETRY_WAIT);
    private static final int MAX_SIZE = 100;

    private final OutboxMessageMapper outboxMessageMapper;
    private final ObjectMapper objectMapper;

    public ErpOutboxService(OutboxMessageMapper outboxMessageMapper, ObjectMapper objectMapper) {
        this.outboxMessageMapper = outboxMessageMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 결의 승인, 반대 분개 트랜잭션 안에서만 실행. 승인이 롤백되면 보낼 행도 함께 사라지고, ERP 장애는 승인을 막지 않음.
     * 전송 본문은 지금 만들어 저장하고 보낼 때 다시 만들지 않음.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(JournalEntry entry, List<JournalLine> lines, String originalEntryNo) {
        List<ErpJournalRequest.Line> requestLines = lines.stream()
                .map(line -> new ErpJournalRequest.Line(line.lineNo(), line.accountCode(), line.debitCreditType(),
                        line.amount(), line.departmentCode()))
                .toList();
        ErpJournalRequest request = new ErpJournalRequest(entry.entryNo(), entry.entryType(), entry.entryDate(),
                YearMonth.parse(entry.accountingMonth(), DB_MONTH).toString(), originalEntryNo, requestLines);
        outboxMessageMapper.insertMessage(entry.journalEntryId(), entry.entryNo(), toJson(request), entry.createdBy());
    }

    @Transactional(readOnly = true)
    public ErpOutboxListResponse list(String status, int page, int size) {
        String sendStatus = status == null || status.isBlank() ? null : status;
        validateQuery(sendStatus, page, size);

        long totalCount = outboxMessageMapper.countMessages(sendStatus);
        List<ErpOutboxListResponse.Item> items = totalCount == 0
                ? List.of()
                : outboxMessageMapper.selectMessages(sendStatus, (page - 1) * size, size).stream()
                        .map(ErpOutboxListResponse.Item::of)
                        .toList();
        return new ErpOutboxListResponse(page, size, totalCount, items);
    }

    private String toJson(ErpJournalRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("ERP 전송 본문 생성 실패 entryNo=" + request.entryNo(), e);
        }
    }

    private void validateQuery(String status, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        if (status != null && !STATUSES.contains(status)) {
            errors.add(new ErrorResponse.FieldError("status", "PENDING, SENT, RETRY_WAIT 중 하나여야 합니다."));
        }
        if (page < 1) {
            errors.add(new ErrorResponse.FieldError("page", "1 이상이어야 합니다."));
        }
        if (size < 1 || size > MAX_SIZE) {
            errors.add(new ErrorResponse.FieldError("size", "1~100 범위여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, errors);
        }
    }
}
