package com.cardsettlement.budget.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.budget.domain.BudgetUsage;
import com.cardsettlement.budget.domain.DepartmentBudget;
import com.cardsettlement.budget.mapper.BudgetTransferMapper;
import com.cardsettlement.budget.mapper.BudgetUsageMapper;
import com.cardsettlement.closing.domain.DepartmentAllocation;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.closing.service.DepartmentAllocator;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.ledger.domain.JournalEntry;

/**
 * 예산 통제. 결의 승인 때 배부 부서의 예산을 차감하고, 반대 분개 때 되돌림.
 * 승인, 반대 분개 트랜잭션 안에서만 실행돼 전표와 예산이 함께 커밋되거나 함께 롤백됨.
 */
@Service
public class BudgetControlService {

    private static final Logger log = LoggerFactory.getLogger(BudgetControlService.class);

    static final String USE = "USE";
    static final String RESTORE = "RESTORE";
    static final String INSUFFICIENT_ON_APPROVAL = "부서 예산 잔액이 부족합니다. 예산 이동 후 다시 승인해 주세요.";

    private final BudgetUsageMapper budgetUsageMapper;
    private final BudgetTransferMapper budgetTransferMapper;
    private final AllocationMapper allocationMapper;

    public BudgetControlService(BudgetUsageMapper budgetUsageMapper, BudgetTransferMapper budgetTransferMapper,
                                AllocationMapper allocationMapper) {
        this.budgetUsageMapper = budgetUsageMapper;
        this.budgetTransferMapper = budgetTransferMapper;
        this.allocationMapper = allocationMapper;
    }

    /**
     * 부서별 사용액 = 전표 비용 합계 × 결의 배부 비율(원 미만 절사, 끝전은 비율이 가장 큰 부서). 예산월은 전표 귀속월.
     * 한 부서라도 예산 행이 없거나 잔액이 모자라면 예외를 던져 승인 전체를 롤백함.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deduct(long claimId, JournalEntry entry, String loginId) {
        String budgetMonth = entry.accountingMonth();
        SortedMap<String, BigDecimal> amounts = allocate(budgetUsageMapper.selectExpenseAmount(entry.journalEntryId()),
                claimId);

        // 교착 방지. 예산 이동과 같은 부서 코드 오름차순(TreeMap = Java 문자열 순서, DB 정렬 설정과 무관)
        for (Map.Entry<String, BigDecimal> department : amounts.entrySet()) {
            DepartmentBudget budget = lock(department.getKey(), budgetMonth);
            if (budget == null) {
                throw new BusinessException(ErrorCode.BUDGET_NOT_ALLOCATED);
            }
            // 잠근 뒤 읽은 잔액으로 판단. 잠그기 전 값이면 동시 승인이 같은 잔액을 두 번 씀
            if (budget.balanceAmount().compareTo(department.getValue()) < 0) {
                // 응답에는 부서를 싣지 않음(API 문구 고정). 거절 사유 추적은 로그로
                log.info("예산 부족 승인 거절 결의={} 부서={} 예산월={} 잔액={} 필요={} traceId={}", claimId,
                        department.getKey(), budgetMonth, budget.balanceAmount(), department.getValue(),
                        TraceIdFilter.currentTraceId());
                throw new BusinessException(ErrorCode.BUDGET_INSUFFICIENT, INSUFFICIENT_ON_APPROVAL);
            }
        }
        amounts.forEach((departmentCode, amount) -> {
            addUsedAmount(departmentCode, budgetMonth, amount, loginId);
            budgetUsageMapper.insertUsage(entry.journalEntryId(), claimId, departmentCode, budgetMonth, USE, amount,
                    loginId);
        });
    }

    /**
     * 반대 분개 비용 합계를 원 결의 비율로 나눠 원 전표를 차감한 예산월로 되돌림.
     * 부서별 복원액은 원 전표 사용액 − 이미 복원한 합을 넘지 않음. 거래별로 나눈 끝전이 원 전표와 달라 사용액이 음수가 되는 것 방지.
     * 원 전표에 차감 기록이 없으면(예산 통제 전 승인) 되돌리지 않음.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(JournalEntry reversal, String createdBy) {
        long originalEntryId = reversal.originalEntryId();
        List<BudgetUsage> uses = budgetUsageMapper.selectUses(originalEntryId);
        if (uses.isEmpty()) {
            return;
        }
        String budgetMonth = uses.get(0).budgetMonth();

        // 같은 원 전표의 다른 거래 취소와 동시에 돌면 이미 복원한 합을 서로 못 봄. 예산 행을 먼저 잠근 뒤 합을 읽음
        for (String departmentCode : new TreeSet<>(uses.stream().map(BudgetUsage::departmentCode).toList())) {
            if (lock(departmentCode, budgetMonth) == null) {
                throw new IllegalStateException("차감한 예산 행이 없음 " + departmentCode + " " + budgetMonth);
            }
        }
        Map<String, BigDecimal> restorable = new HashMap<>();
        uses.forEach(use -> restorable.put(use.departmentCode(), use.usageAmount()));
        budgetUsageMapper.selectRestoredSums(originalEntryId)
                .forEach(restored -> restorable.merge(restored.departmentCode(), restored.usageAmount().negate(),
                        BigDecimal::add));

        BigDecimal reversedExpense = budgetUsageMapper.selectExpenseAmount(reversal.journalEntryId()).negate();
        allocate(reversedExpense, reversal.sourceClaimId()).forEach((departmentCode, amount) -> {
            BigDecimal restoreAmount = amount.min(restorable.getOrDefault(departmentCode, BigDecimal.ZERO));
            if (restoreAmount.signum() <= 0) {
                return;
            }
            addUsedAmount(departmentCode, budgetMonth, restoreAmount.negate(), createdBy);
            budgetUsageMapper.insertUsage(reversal.journalEntryId(), reversal.sourceClaimId(), departmentCode,
                    budgetMonth, RESTORE, restoreAmount, createdBy);
        });
    }

    /**
     * 마감 배부와 같은 계산. 0원인 부서는 잠그지도 기록하지도 않음(사용 금액 > 0 CHECK).
     */
    private SortedMap<String, BigDecimal> allocate(BigDecimal expenseAmount, long claimId) {
        SortedMap<String, BigDecimal> amounts = new TreeMap<>();
        if (expenseAmount.signum() <= 0) {
            return amounts;
        }
        for (DepartmentAllocation allocation : DepartmentAllocator.allocate(expenseAmount,
                allocationMapper.selectRatios(List.of(claimId)))) {
            if (allocation.amount().signum() > 0) {
                amounts.put(allocation.departmentCode(), allocation.amount());
            }
        }
        return amounts;
    }

    private DepartmentBudget lock(String departmentCode, String budgetMonth) {
        try {
            return budgetTransferMapper.selectForUpdate(departmentCode, budgetMonth);
        } catch (CannotAcquireLockException e) {
            // WAIT 2 초과(예산 이동, 다른 승인과 겹침). 승인 전체 롤백, 결의는 SUBMITTED로 남아 다시 승인 가능
            log.warn("예산 행 락 대기 초과 부서={} 예산월={} traceId={}", departmentCode, budgetMonth,
                    TraceIdFilter.currentTraceId());
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        }
    }

    private void addUsedAmount(String departmentCode, String budgetMonth, BigDecimal delta, String loginId) {
        if (budgetUsageMapper.addUsedAmount(departmentCode, budgetMonth, delta, loginId) != 1) {
            throw new IllegalStateException("잠근 예산 행을 갱신하지 못함 " + departmentCode + " " + budgetMonth);
        }
    }
}
