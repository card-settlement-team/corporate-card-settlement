package com.cardsettlement.mock.card.common.error;

import org.springframework.http.HttpStatus;

public class CardApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public CardApiException(HttpStatus status, String code, String message) {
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
