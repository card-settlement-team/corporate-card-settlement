package com.cardsettlement.budget.domain;

import java.math.BigDecimal;

/**
 * 부서별 예산 사용 금액. 원 전표의 차감(USE)이나 이미 복원한 합계를 담음.
 */
public record BudgetUsage(String departmentCode, String budgetMonth, BigDecimal usageAmount) {
}
