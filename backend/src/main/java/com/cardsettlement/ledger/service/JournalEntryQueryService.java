package com.cardsettlement.ledger.service;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.closing.service.MonthlyClosingService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.JournalEntrySummary;
import com.cardsettlement.ledger.domain.ReversalLink;
import com.cardsettlement.ledger.dto.JournalEntryDetailResponse;
import com.cardsettlement.ledger.dto.JournalEntryListResponse;
import com.cardsettlement.ledger.mapper.JournalEntryQueryMapper;

/**
 * 재무 화면의 전표 목록과 상세 조회. 원 전표와 반대 분개를 서로 연결해 보여 줌.
 */
@Service
public class JournalEntryQueryService {

    private static final DateTimeFormatter DB_MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final Set<String> ENTRY_TYPES = Set.of(JournalEntry.NORMAL, JournalEntry.REVERSAL);
    private static final int MAX_SIZE = 100;

    private final JournalEntryQueryMapper journalEntryQueryMapper;

    public JournalEntryQueryService(JournalEntryQueryMapper journalEntryQueryMapper) {
        this.journalEntryQueryMapper = journalEntryQueryMapper;
    }

    @Transactional(readOnly = true)
    public JournalEntryListResponse list(String month, String entryType, int page, int size) {
        String accountingMonth = MonthlyClosingService.parseMonth(month).format(DB_MONTH);
        String type = entryType == null || entryType.isBlank() ? null : entryType;
        validateQuery(type, page, size);

        long totalCount = journalEntryQueryMapper.countEntries(accountingMonth, type);
        List<JournalEntrySummary> entries = totalCount == 0
                ? List.of()
                : journalEntryQueryMapper.selectEntries(accountingMonth, type, (page - 1) * size, size);
        Map<Long, List<Long>> reversals = reversalsOf(entries.stream().map(JournalEntrySummary::journalEntryId).toList());

        List<JournalEntryListResponse.Item> items = entries.stream()
                .map(e -> new JournalEntryListResponse.Item(e.journalEntryId(), e.entryNo(), e.entryType(),
                        e.entryDate(), toApiMonth(e.accountingMonth()), e.claimId(), e.debitTotal(), e.creditTotal(),
                        e.isBalanced(), e.originalEntryId(), reversals.getOrDefault(e.journalEntryId(), List.of())))
                .toList();
        return new JournalEntryListResponse(page, size, totalCount, items);
    }

    @Transactional(readOnly = true)
    public JournalEntryDetailResponse detail(long journalEntryId) {
        JournalEntrySummary entry = journalEntryQueryMapper.selectEntry(journalEntryId);
        if (entry == null) {
            throw new BusinessException(ErrorCode.JOURNAL_ENTRY_NOT_FOUND);
        }
        List<Long> reversalEntryIds = reversalsOf(List.of(journalEntryId)).getOrDefault(journalEntryId, List.of());
        return new JournalEntryDetailResponse(entry.journalEntryId(), entry.entryNo(), entry.entryType(),
                entry.entryDate(), toApiMonth(entry.accountingMonth()), entry.claimId(), entry.originalEntryId(),
                entry.reversalCardTransactionId(), reversalEntryIds, entry.debitTotal(), entry.creditTotal(),
                entry.isBalanced(), journalEntryQueryMapper.selectLines(journalEntryId));
    }

    // 원 전표 ID별 반대 분개 ID 목록. 반대 분개는 귀속월이 원 전표와 다를 수 있어 월 조건 없이 찾음
    private Map<Long, List<Long>> reversalsOf(List<Long> originalEntryIds) {
        if (originalEntryIds.isEmpty()) {
            return Map.of();
        }
        return journalEntryQueryMapper.selectReversalLinks(originalEntryIds).stream()
                .collect(Collectors.groupingBy(ReversalLink::originalEntryId,
                        Collectors.mapping(ReversalLink::reversalEntryId, Collectors.toList())));
    }

    private void validateQuery(String entryType, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        if (entryType != null && !ENTRY_TYPES.contains(entryType)) {
            errors.add(new ErrorResponse.FieldError("entryType", "NORMAL 또는 REVERSAL이어야 합니다."));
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

    private static String toApiMonth(String accountingMonth) {
        return YearMonth.parse(accountingMonth, DB_MONTH).toString();
    }
}
