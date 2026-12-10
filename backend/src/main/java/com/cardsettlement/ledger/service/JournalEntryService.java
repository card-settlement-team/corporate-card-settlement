package com.cardsettlement.ledger.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.approval.domain.ClaimItem;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.erp.service.ErpOutboxService;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.JournalLine;
import com.cardsettlement.ledger.domain.PendingCancel;
import com.cardsettlement.ledger.mapper.JournalEntryMapper;

/**
 * 승인된 결의의 전표와 카드 취소의 반대 분개 생성. 호출한 쪽 트랜잭션 안에서만 실행됨.
 */
@Service
public class JournalEntryService {

    static final String VAT_RECEIVABLE = "135";
    static final String ACCOUNTS_PAYABLE = "253";

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String CLOSING = "CLOSING";

    private final JournalEntryMapper journalEntryMapper;
    private final ErpOutboxService erpOutboxService;
    private final Clock clock;

    public JournalEntryService(JournalEntryMapper journalEntryMapper, ErpOutboxService erpOutboxService, Clock clock) {
        this.journalEntryMapper = journalEntryMapper;
        this.erpOutboxService = erpOutboxService;
        this.clock = clock;
    }

    /**
     * 카드 거래마다 차변 비용(공급가)·부가세대급금(부가세), 대변 미지급금(거래 금액).
     * 차변 합계와 대변 합계가 다르면 저장하지 않음.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public JournalEntry createForClaim(long claimId, List<ClaimItem> items, String loginId) {
        // 마감 시작(SHARE)이 이 커밋까지 기다림. 귀속월 확인 뒤 마감이 끼어들면 이 전표가 마감에서 빠짐
        journalEntryMapper.lockForEntryCreation();
        String accountingMonth = resolveAccountingMonth(items);

        long journalEntryId = journalEntryMapper.nextJournalEntryId();
        LocalDate entryDate = LocalDate.now(clock);
        List<JournalLine> lines = buildLines(journalEntryId, items, loginId);
        verifyBalanced(lines);

        JournalEntry entry = JournalEntry.normal(journalEntryId, entryNo(journalEntryId, entryDate), entryDate,
                accountingMonth, claimId, "지출결의 " + claimId, loginId);
        journalEntryMapper.insertEntry(entry);
        lines.forEach(journalEntryMapper::insertLine);
        // ERP 전송 대상도 전표와 같은 트랜잭션. 승인이 롤백되면 보낼 행도 없음
        erpOutboxService.enqueue(entry, lines, null);
        return entry;
    }

    /**
     * 원 전표에서 취소된 카드 거래의 줄만 차대를 뒤집어 반대 분개 생성. 원 전표는 그대로 둠.
     * 귀속월은 취소 거래일의 월. 확정된 달이면 다음 열린 달, 마감 중이면 409(호출한 쪽이 다음 주기로 미룸).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public JournalEntry createReversal(PendingCancel cancel, String createdBy) {
        // 승인 전표와 같은 순서 규칙. 귀속월 확인 뒤 마감이 끼어들면 이 반대 분개가 마감에서 빠짐
        journalEntryMapper.lockForEntryCreation();
        String accountingMonth = openMonthFrom(YearMonth.from(cancel.canceledAt()));

        long journalEntryId = journalEntryMapper.nextJournalEntryId();
        LocalDate entryDate = LocalDate.now(clock);
        List<JournalLine> lines = new ArrayList<>();
        for (JournalLine line : journalEntryMapper.selectLinesOfTransaction(cancel.originalEntryId(),
                cancel.approvalTransactionId())) {
            lines.add(line.reversed(journalEntryId, lines.size() + 1, cancel.cancelTransactionId(), createdBy));
        }
        verifyBalanced(lines);

        JournalEntry entry = JournalEntry.reversal(journalEntryId, entryNo(journalEntryId, entryDate), entryDate,
                accountingMonth, cancel.sourceClaimId(), cancel.originalEntryId(), cancel.cancelTransactionId(),
                "카드 취소 " + cancel.approvalNo() + " (원 전표 " + cancel.originalEntryNo() + ")", createdBy);
        // 같은 취소의 반대 분개가 이미 있으면 uk_journal_entry_2 위반 → 호출한 쪽이 건너뜀
        journalEntryMapper.insertEntry(entry);
        lines.forEach(journalEntryMapper::insertLine);
        erpOutboxService.enqueue(entry, lines, cancel.originalEntryNo());
        return entry;
    }

    private static String entryNo(long journalEntryId, LocalDate entryDate) {
        return "JE" + entryDate.format(DateTimeFormatter.BASIC_ISO_DATE) + String.format("%06d", journalEntryId);
    }

    /**
     * 귀속월은 카드 거래일의 월. 확정된 달이면 다음 열린 달, 마감 중이면 409.
     */
    private String resolveAccountingMonth(List<ClaimItem> items) {
        Set<String> months = items.stream()
                .map(item -> YearMonth.from(item.transactedAt()))
                .distinct()
                .map(this::openMonthFrom)
                .collect(Collectors.toSet());
        if (months.size() != 1) {
            // 청구 대사는 카드사·월 단위. 한 전표에 두 달이 섞이면 앞 달 금액이 다른 달 대사로 넘어감
            throw new BusinessException(ErrorCode.CLAIM_SPANS_MONTHS);
        }
        return months.iterator().next();
    }

    private String openMonthFrom(YearMonth transactedMonth) {
        YearMonth month = transactedMonth;
        String status;
        while ((status = journalEntryMapper.selectClosingStatus(month.format(MONTH))) != null) {
            if (CLOSING.equals(status)) {
                throw new BusinessException(ErrorCode.CLOSING_IN_PROGRESS);
            }
            month = month.plusMonths(1);
        }
        return month.format(MONTH);
    }

    private List<JournalLine> buildLines(long journalEntryId, List<ClaimItem> items, String loginId) {
        List<JournalLine> lines = new ArrayList<>();
        for (ClaimItem item : items) {
            addLine(lines, journalEntryId, item, item.accountCode(), JournalLine.DEBIT, item.supplyAmount(), loginId);
            addLine(lines, journalEntryId, item, VAT_RECEIVABLE, JournalLine.DEBIT, item.vatAmount(), loginId);
            addLine(lines, journalEntryId, item, ACCOUNTS_PAYABLE, JournalLine.CREDIT, item.totalAmount(), loginId);
        }
        return lines;
    }

    private void addLine(List<JournalLine> lines, long journalEntryId, ClaimItem item, String accountCode,
                         String debitCreditType, BigDecimal amount, String loginId) {
        // 분개 줄 금액은 0보다 커야 함. 면세 거래의 부가세 0원 줄은 만들지 않음
        if (amount.signum() == 0) {
            return;
        }
        lines.add(new JournalLine(journalEntryId, lines.size() + 1, accountCode, debitCreditType, amount,
                item.departmentCode(), item.cardCompanyCode(), item.cardTransactionId(), loginId));
    }

    private void verifyBalanced(List<JournalLine> lines) {
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (JournalLine line : lines) {
            if (line.isDebit()) {
                debit = debit.add(line.amount());
            } else {
                credit = credit.add(line.amount());
            }
        }
        if (lines.isEmpty() || debit.compareTo(credit) != 0) {
            throw new BusinessException(ErrorCode.JOURNAL_NOT_BALANCED);
        }
    }
}
