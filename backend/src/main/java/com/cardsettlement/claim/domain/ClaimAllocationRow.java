package com.cardsettlement.claim.domain;

public record ClaimAllocationRow(
        String departmentCode,
        String departmentName,
        int rate) {
}
