package com.cardsettlement.closing.domain;

import java.math.BigDecimal;

public record DepartmentAllocation(String departmentCode, int rate, BigDecimal amount, boolean remainder) {
}
