package com.cardsettlement.budget.dto;

import java.math.BigDecimal;
import java.util.List;

public record BudgetListResponse(List<Item> items) {

    public record Item(
            String departmentCode,
            String departmentName,
            BigDecimal budgetAmount,
            BigDecimal usedAmount,
            BigDecimal balanceAmount) {
    }
}
