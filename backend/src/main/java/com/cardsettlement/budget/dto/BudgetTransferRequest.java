package com.cardsettlement.budget.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record BudgetTransferRequest(
        @NotBlank String month,
        @NotBlank String fromDepartmentCode,
        @NotBlank String toDepartmentCode,
        // NUMBER(15)는 소수를 반올림해 저장함. 원 미만이 들어오면 이동 금액과 저장 금액이 달라짐
        @NotNull @Positive @Digits(integer = 15, fraction = 0) BigDecimal amount) {
}
