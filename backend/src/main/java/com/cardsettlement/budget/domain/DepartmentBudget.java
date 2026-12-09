package com.cardsettlement.budget.domain;

import java.math.BigDecimal;

public record DepartmentBudget(
        String departmentCode,
        String budgetMonth,
        BigDecimal budgetAmount,
        BigDecimal balanceAmount) {
}
