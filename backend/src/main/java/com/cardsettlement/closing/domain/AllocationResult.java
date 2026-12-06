package com.cardsettlement.closing.domain;

import java.math.BigDecimal;

/**
 * allocation_result 한 행. 마감 실행 ID는 이 행을 처음 넣은 실행.
 */
public record AllocationResult(
        String closingMonth,
        long journalEntryId,
        String departmentCode,
        long closingRunId,
        BigDecimal baseAmount,
        int allocationRate,
        BigDecimal allocatedAmount,
        String remainderYn,
        String createdBy) {

    public static AllocationResult of(String closingMonth, long closingRunId, AllocationTarget target,
                                      DepartmentAllocation allocation, String createdBy) {
        return new AllocationResult(closingMonth, target.journalEntryId(), allocation.departmentCode(), closingRunId,
                target.baseAmount(), allocation.rate(), allocation.amount(), allocation.remainder() ? "Y" : "N",
                createdBy);
    }
}
