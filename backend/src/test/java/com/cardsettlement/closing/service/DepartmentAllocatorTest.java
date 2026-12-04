package com.cardsettlement.closing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.closing.domain.AllocationRatio;
import com.cardsettlement.closing.domain.DepartmentAllocation;

class DepartmentAllocatorTest {

    @Test
    @DisplayName("원 미만은 절사하고 남는 끝전은 비율이 가장 큰 부서에 더해 합계가 원 금액과 같다")
    void remainderGoesToLargestRate() {
        List<DepartmentAllocation> result = DepartmentAllocator.allocate(won(10001),
                List.of(ratio("D110", 70), ratio("D120", 30)));

        assertThat(result).containsExactly(
                new DepartmentAllocation("D110", 70, won(7001), true),
                new DepartmentAllocation("D120", 30, won(3000), false));
        assertThat(sum(result)).isEqualByComparingTo(won(10001));
    }

    @Test
    @DisplayName("세 부서로 나눠 끝전이 2원이면 2원 모두 비율이 가장 큰 부서에 더한다")
    void remainderOfTwoWon() {
        List<DepartmentAllocation> result = DepartmentAllocator.allocate(won(10002),
                List.of(ratio("D110", 33), ratio("D120", 33), ratio("D130", 34)));

        // 3300.66 → 3300, 3300.66 → 3300, 3400.68 → 3400, 끝전 2
        assertThat(result).extracting(DepartmentAllocation::amount)
                .containsExactly(won(3300), won(3300), won(3402));
        assertThat(sum(result)).isEqualByComparingTo(won(10002));
    }

    @Test
    @DisplayName("끝전을 더하지 않고 절사만 하면 합계가 원 금액보다 1~2원 모자란다")
    void truncationAloneLosesWon() {
        BigDecimal base = won(10002);
        BigDecimal truncatedOnly = List.of(33, 33, 34).stream()
                .map(rate -> base.multiply(BigDecimal.valueOf(rate)).divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertThat(base.subtract(truncatedOnly)).isEqualByComparingTo(won(2));
    }

    @Test
    @DisplayName("비율이 같은 부서끼리는 부서 코드가 작은 부서가 끝전을 받는다")
    void tieGoesToSmallestDepartmentCode() {
        List<DepartmentAllocation> result = DepartmentAllocator.allocate(won(10001),
                List.of(ratio("D120", 50), ratio("D110", 50)));

        assertThat(result).containsExactly(
                new DepartmentAllocation("D120", 50, won(5000), false),
                new DepartmentAllocation("D110", 50, won(5001), true));
    }

    @Test
    @DisplayName("반대 분개(음수)는 0 방향으로 절사해 원 전표와 부호만 반대인 금액이 나온다")
    void reversalIsMirrorOfOriginal() {
        List<AllocationRatio> ratios = List.of(ratio("D110", 70), ratio("D120", 30));

        List<DepartmentAllocation> reversal = DepartmentAllocator.allocate(won(-10001), ratios);

        assertThat(reversal).containsExactly(
                new DepartmentAllocation("D110", 70, won(-7001), true),
                new DepartmentAllocation("D120", 30, won(-3000), false));
    }

    @Test
    @DisplayName("나누어 떨어지면 끝전 표시를 하지 않는다")
    void noRemainder() {
        List<DepartmentAllocation> result = DepartmentAllocator.allocate(won(10000),
                List.of(ratio("D110", 70), ratio("D120", 30)));

        assertThat(result).extracting(DepartmentAllocation::remainder).containsOnly(false);
    }

    @Test
    @DisplayName("비율 합계가 100이 아니면 배부하지 않는다")
    void rejectsRatesNotSummingTo100() {
        assertThatThrownBy(() -> DepartmentAllocator.allocate(won(10000),
                List.of(ratio("D110", 70), ratio("D120", 20))))
                .isInstanceOf(IllegalStateException.class);
    }

    private static AllocationRatio ratio(String departmentCode, int rate) {
        return new AllocationRatio(1L, departmentCode, rate);
    }

    private static BigDecimal won(long amount) {
        return BigDecimal.valueOf(amount);
    }

    private static BigDecimal sum(List<DepartmentAllocation> allocations) {
        return allocations.stream().map(DepartmentAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
