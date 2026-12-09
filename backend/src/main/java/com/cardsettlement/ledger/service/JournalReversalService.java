package com.cardsettlement.ledger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.budget.service.BudgetControlService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.PendingCancel;
import com.cardsettlement.ledger.dto.ReversalResult;
import com.cardsettlement.ledger.mapper.JournalEntryMapper;

/**
 * 카드 취소가 들어온 거래의 반대 분개 생성과 예산 복원. 카드 내역 수신 주기마다 호출됨.
 * 원 승인에 전표가 없으면(결의 전·결재 대기) 만들지 않음. 그 결의는 승인 때 409로 막힘.
 */
@Service
public class JournalReversalService {

    private static final Logger log = LoggerFactory.getLogger(JournalReversalService.class);

    private final JournalEntryMapper journalEntryMapper;
    private final JournalEntryService journalEntryService;
    private final BudgetControlService budgetControlService;
    private final TransactionTemplate transactionTemplate;

    public JournalReversalService(JournalEntryMapper journalEntryMapper, JournalEntryService journalEntryService,
                                  BudgetControlService budgetControlService,
                                  PlatformTransactionManager transactionManager) {
        this.journalEntryMapper = journalEntryMapper;
        this.journalEntryService = journalEntryService;
        this.budgetControlService = budgetControlService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 반대 분개가 없는 취소를 모두 찾아 취소마다 따로 커밋. 마감 중, 예산 행 락 대기 초과, 실패한 건은 남겨 두고 다음 주기에 다시 찾음.
     */
    public ReversalResult reversePendingCancels(String createdBy) {
        int created = 0;
        int waiting = 0;
        int failed = 0;
        for (PendingCancel cancel : journalEntryMapper.selectPendingCancels()) {
            if (cancel.cancelAmount().compareTo(cancel.approvalAmount()) != 0) {
                // 부분 취소는 범위 밖. 원 줄을 그대로 뒤집으면 취소 금액보다 많이 빠져 청구 대사가 어긋남
                log.error("반대 분개 보류: 취소 금액이 원 승인 금액과 다름 승인번호={} 취소 거래={} 취소 금액={} 승인 금액={}",
                        cancel.approvalNo(), cancel.cancelTransactionId(), cancel.cancelAmount(), cancel.approvalAmount());
                failed++;
                continue;
            }
            try {
                // 반대 분개와 예산 복원은 한 트랜잭션. 하나만 커밋되면 사용액이 전표와 어긋남
                transactionTemplate.executeWithoutResult(status -> {
                    JournalEntry reversal = journalEntryService.createReversal(cancel, createdBy);
                    budgetControlService.restore(reversal, createdBy);
                });
                created++;
            } catch (DuplicateKeyException e) {
                // 동시 수신이 같은 취소의 반대 분개를 먼저 커밋함
                log.info("반대 분개 이미 있음 취소 거래={}", cancel.cancelTransactionId());
            } catch (BusinessException e) {
                // 예산 행 락 대기 초과도 롤백된 채 남아 다음 주기에 다시 찾음
                if (e.getErrorCode() == ErrorCode.CLOSING_IN_PROGRESS || e.getErrorCode() == ErrorCode.LOCK_TIMEOUT) {
                    waiting++;
                } else {
                    log.error("반대 분개 실패 취소 거래={}", cancel.cancelTransactionId(), e);
                    failed++;
                }
            } catch (RuntimeException e) {
                // 한 건 오류로 뒤의 취소까지 매 주기 막히지 않게 다음 건으로 넘어감
                log.error("반대 분개 실패 취소 거래={}", cancel.cancelTransactionId(), e);
                failed++;
            }
        }
        ReversalResult result = new ReversalResult(created, waiting, failed);
        if (created + waiting + failed > 0) {
            log.info("반대 분개 생성={} 대기={} 실패={}", created, waiting, failed);
        }
        return result;
    }
}
