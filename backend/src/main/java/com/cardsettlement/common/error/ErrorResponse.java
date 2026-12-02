package com.cardsettlement.common.error;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 모든 API 오류 응답 본문. fieldErrors는 400에서만 내려감.
 */
public record ErrorResponse(
        String code,
        String message,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<FieldError> fieldErrors,
        String traceId) {

    public static ErrorResponse of(ErrorCode errorCode, List<FieldError> fieldErrors, String traceId) {
        return new ErrorResponse(errorCode.name(), errorCode.getMessage(), fieldErrors, traceId);
    }

    public record FieldError(String field, String message) {
    }
}
