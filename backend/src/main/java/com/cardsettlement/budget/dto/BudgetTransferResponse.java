package com.cardsettlement.budget.dto;

import java.math.BigDecimal;

public record BudgetTransferResponse(
        long budgetTransferId,
        BigDecimal fromBalanceAmount,
        BigDecimal toBalanceAmount) {
}
