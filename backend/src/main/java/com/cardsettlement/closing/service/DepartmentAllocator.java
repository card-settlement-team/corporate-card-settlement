package com.cardsettlement.closing.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.cardsettlement.closing.domain.AllocationRatio;
import com.cardsettlement.closing.domain.DepartmentAllocation;

/**
 * 전표 비용을 결의의 부서 배부 비율로 나눔.
 */
public final class DepartmentAllocator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    // 비율이 같으면 부서 코드가 작은 부서. 재실행해도 끝전이 같은 부서로 감
    private static final Comparator<AllocationRatio> REMAINDER_FIRST = Comparator
            .comparingInt(AllocationRatio::rate).reversed()
            .thenComparing(AllocationRatio::departmentCode);

    private DepartmentAllocator() {
    }

    /**
     * 부서별 금액 = 대상 금액 × 비율을 원 미만 절사. 끝전은 비율이 가장 큰 부서에 더해 합계 = 대상 금액.
     * 반대 분개(음수)도 0 방향 절사라 원 전표와 부호만 반대인 금액이 나옴.
     */
    public static List<DepartmentAllocation> allocate(BigDecimal baseAmount, List<AllocationRatio> ratios) {
        if (ratios.stream().mapToInt(AllocationRatio::rate).sum() != 100) {
            // 합이 100이 아니면 차액이 끝전 자리에 몰려 부서 비용이 틀어짐. 마감을 멈추고 결의 데이터 확인
            throw new IllegalStateException("배부 비율 합계가 100이 아님 비율=" + ratios);
        }
        String remainderDepartment = ratios.stream().min(REMAINDER_FIRST).orElseThrow().departmentCode();

        BigDecimal allocated = BigDecimal.ZERO;
        List<BigDecimal> amounts = new ArrayList<>();
        for (AllocationRatio ratio : ratios) {
            BigDecimal amount = baseAmount.multiply(BigDecimal.valueOf(ratio.rate()))
                    .divide(HUNDRED, 0, RoundingMode.DOWN);
            amounts.add(amount);
            allocated = allocated.add(amount);
        }
        BigDecimal remainder = baseAmount.subtract(allocated);

        List<DepartmentAllocation> result = new ArrayList<>();
        for (int i = 0; i < ratios.size(); i++) {
            AllocationRatio ratio = ratios.get(i);
            boolean takesRemainder = remainder.signum() != 0 && ratio.departmentCode().equals(remainderDepartment);
            BigDecimal amount = takesRemainder ? amounts.get(i).add(remainder) : amounts.get(i);
            result.add(new DepartmentAllocation(ratio.departmentCode(), ratio.rate(), amount, takesRemainder));
        }
        return result;
    }
}
