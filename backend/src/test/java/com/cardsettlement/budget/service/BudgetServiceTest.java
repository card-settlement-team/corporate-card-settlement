package com.cardsettlement.budget.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.budget.dto.BudgetListResponse;
import com.cardsettlement.budget.mapper.BudgetMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;

@ExtendWith(MockitoExtension.class)
class BudgetServiceTest {

    @Mock
    BudgetMapper budgetMapper;

    @InjectMocks
    BudgetService budgetService;

    @Test
    @DisplayName("BUD-001: YYYY-MM을 YYYYMM으로 변환해 부서 예산 목록을 조회한다")
    void listByMonthSuccess() {
        when(budgetMapper.selectBudgetsByMonth("202612")).thenReturn(List.of(
                new BudgetListResponse.Item("D110", "영업1팀",
                        BigDecimal.valueOf(5000000), BigDecimal.valueOf(900000), BigDecimal.valueOf(4100000))));

        BudgetListResponse result = budgetService.listByMonth("2026-12");

        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).departmentCode()).isEqualTo("D110");
        assertThat(result.items().get(0).budgetAmount()).isEqualByComparingTo("5000000");
        assertThat(result.items().get(0).usedAmount()).isEqualByComparingTo("900000");
        assertThat(result.items().get(0).balanceAmount()).isEqualByComparingTo("4100000");
    }

    @Test
    @DisplayName("BUD-001: month 형식이 YYYY-MM이 아니면 400 INVALID_REQUEST(field: month)")
    void rejectsInvalidMonthFormat() {
        assertThatThrownBy(() -> budgetService.listByMonth("202612"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("month");
                });
    }
}
