package com.cardsettlement.common.external;

/**
 * 외부 기관 호출 실패. httpStatus가 null이면 응답을 받지 못한 것(시간 초과·연결 실패)으로,
 * 상대가 처리했는지 알 수 없음.
 */
public class ExternalCallException extends RuntimeException {

    private final ExternalSystem target;
    private final Integer httpStatus;
    private final String responseBody;

    public ExternalCallException(ExternalSystem target, Integer httpStatus, String responseBody, Throwable cause) {
        super(target + " 호출 실패 status=" + httpStatus, cause);
        this.target = target;
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
    }

    public boolean isNoResponse() {
        return httpStatus == null;
    }

    public ExternalSystem getTarget() {
        return target;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }
}
