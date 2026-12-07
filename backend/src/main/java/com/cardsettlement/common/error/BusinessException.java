package com.cardsettlement.common.error;

import java.util.List;

public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final String customMessage;
    private final List<ErrorResponse.FieldError> fieldErrors;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, null, null);
    }

    public BusinessException(ErrorCode errorCode, String customMessage) {
        this(errorCode, customMessage, null);
    }

    public BusinessException(ErrorCode errorCode, List<ErrorResponse.FieldError> fieldErrors) {
        this(errorCode, null, fieldErrors);
    }

    public BusinessException(ErrorCode errorCode, String customMessage, List<ErrorResponse.FieldError> fieldErrors) {
        super(customMessage != null ? customMessage : errorCode.name());
        this.errorCode = errorCode;
        this.customMessage = customMessage;
        this.fieldErrors = fieldErrors;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public String getDisplayMessage() {
        return customMessage != null ? customMessage : errorCode.getMessage();
    }

    public List<ErrorResponse.FieldError> getFieldErrors() {
        return fieldErrors;
    }
}
