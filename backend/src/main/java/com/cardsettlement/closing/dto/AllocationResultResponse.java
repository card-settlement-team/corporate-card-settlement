package com.cardsettlement.closing.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 부서 배부 결과. summary와 합계는 마감월 전체, items는 부서 조건과 페이지를 적용한 전표별 배부.
 */
public record AllocationResultResponse(
        List<DepartmentSummary> summary,
        BigDecimal totalAllocatedAmount,
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public record DepartmentSummary(String departmentCode, String departmentName, BigDecimal allocatedAmount,
                                    int entryCount) {
    }

    public record Item(long journalEntryId, String entryNo, String departmentCode, BigDecimal baseAmount, int rate,
                       BigDecimal allocatedAmount, boolean remainder) {
    }

    public static AllocationResultResponse of(List<DepartmentSummary> summary, int page, int size, long totalCount,
                                              List<Item> items) {
        BigDecimal total = summary.stream()
                .map(DepartmentSummary::allocatedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new AllocationResultResponse(summary, total, page, size, totalCount, items);
    }
}
