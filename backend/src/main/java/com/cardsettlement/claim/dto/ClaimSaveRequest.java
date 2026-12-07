package com.cardsettlement.claim.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ClaimSaveRequest(
        @NotEmpty(message = "1건 이상 선택해 주세요.")
        List<@Valid ItemRequest> items,
        List<@Valid AllocationRequest> allocations) {

    public record ItemRequest(
            @NotNull(message = "필수입니다.")
            Long cardTransactionId,
            @Size(max = 10, message = "10자 이하로 입력해 주세요.")
            String accountCode,
            @Size(max = 200, message = "200자 이하로 입력해 주세요.")
            String purpose) {
    }

    public record AllocationRequest(
            @NotBlank(message = "필수입니다.")
            @Size(max = 10, message = "10자 이하로 입력해 주세요.")
            String departmentCode,
            @NotNull(message = "필수입니다.")
            @Min(value = 1, message = "1~100 범위여야 합니다.")
            @Max(value = 100, message = "1~100 범위여야 합니다.")
            Integer rate) {
    }
}
