package com.cardsettlement.mock.bank.common.error;

import org.springframework.http.HttpStatus;

public class BankApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public BankApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
