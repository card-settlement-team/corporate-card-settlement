package com.cardsettlement.approval.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.approval.domain.ClaimItem;
import com.cardsettlement.approval.domain.ExpenseClaim;
import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.mapper.ClaimApprovalMapper;
import com.cardsettlement.budget.service.BudgetControlService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.service.JournalEntryService;

/**
 * 지출결의 승인·반려. 승인은 결의 상태 변경·결재 이력·전표 생성·예산 차감을 한 트랜잭션으로 처리.
 */
@Service
public class ClaimApprovalService {

    static final int REASON_MAX_LENGTH = 500;

    private final ClaimApprovalMapper claimApprovalMapper;
    private final JournalEntryService journalEntryService;
    private final BudgetControlService budgetControlService;
    private final Clock clock;

    public ClaimApprovalService(ClaimApprovalMapper claimApprovalMapper, JournalEntryService journalEntryService,
                                BudgetControlService budgetControlService, Clock clock) {
        this.claimApprovalMapper = claimApprovalMapper;
        this.journalEntryService = journalEntryService;
        this.budgetControlService = budgetControlService;
        this.clock = clock;
    }

    /**
     * SUBMITTED 결의만 승인. 취소된 카드 내역이 담겼으면 409(반려 후 수정).
     * 전표 생성이나 예산 차감이 실패하면(예산 부족 409 등) 승인도 롤백되어 결의는 SUBMITTED로 남음.
     */
    @Transactional
    public ClaimDecisionResult approve(long claimId, long memberId, String loginId) {
        lockForDecision(claimId, memberId);

        List<ClaimItem> items = claimApprovalMapper.selectItems(claimId);
        if (items.stream().anyMatch(ClaimItem::canceled)) {
            throw new BusinessException(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION);
        }
        JournalEntry entry = journalEntryService.createForClaim(claimId, items, loginId);
        // 예산 행은 마지막에 잠금. 결의 행 → 전표 테이블 → 예산 행 순서라 예산 이동, 마감 시작과 순서가 엇갈리지 않음
        budgetControlService.deduct(claimId, entry, loginId);

        LocalDateTime decidedAt = now();
        claimApprovalMapper.updateDecision(claimId, ExpenseClaim.APPROVED, decidedAt, loginId);
        claimApprovalMapper.insertHistory(claimId, "APPROVE", memberId, null, decidedAt, loginId);
        return ClaimDecisionResult.approved(claimId, entry, decidedAt);
    }

    /**
     * SUBMITTED 결의만 반려. 사유 1~500자 필수. 작성자가 고쳐 다시 상신함.
     */
    @Transactional
    public ClaimDecisionResult reject(long claimId, String reason, long memberId, String loginId) {
        if (reason == null || reason.isBlank() || reason.length() > REASON_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("reason", "1~500자로 입력해 주세요.")));
        }
        lockForDecision(claimId, memberId);

        LocalDateTime decidedAt = now();
        claimApprovalMapper.updateDecision(claimId, ExpenseClaim.REJECTED, decidedAt, loginId);
        claimApprovalMapper.insertHistory(claimId, "REJECT", memberId, reason, decidedAt, loginId);
        return ClaimDecisionResult.rejected(claimId, decidedAt);
    }

    /**
     * 상신 때 결의에 저장한 결재자만 결재. 작성자 본인은 결재자로 지정돼 있어도 거부.
     */
    private ExpenseClaim lockForDecision(long claimId, long memberId) {
        // 동시 승인 시 전표 중복 생성 방지. 결의 행 잠근 뒤 상태 재확인
        ExpenseClaim claim = claimApprovalMapper.selectForUpdate(claimId);
        if (claim == null) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_FOUND);
        }
        if (claim.writerMemberId() == memberId) {
            throw new BusinessException(ErrorCode.SELF_APPROVAL_NOT_ALLOWED);
        }
        if (!Objects.equals(claim.approverMemberId(), memberId)) {
            throw new BusinessException(ErrorCode.NOT_CLAIM_APPROVER);
        }
        if (!ExpenseClaim.SUBMITTED.equals(claim.claimStatus())) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_SUBMITTED);
        }
        return claim;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
