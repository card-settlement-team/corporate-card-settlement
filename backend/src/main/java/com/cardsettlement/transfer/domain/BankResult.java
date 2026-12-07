package com.cardsettlement.transfer.domain;

/**
 * 은행 호출 결과를 이체 상태 판단에 필요한 만큼만 정리한 것. httpStatus가 null이면 응답을 받지 못함.
 */
public record BankResult(
        Kind kind,
        Integer httpStatus,
        String bankTransactionNo,
        String resultCode,
        String resultMessage,
        String detail) {

    public enum Kind {
        DONE,
        FAILED,
        // 같은 이체번호로 다른 내용이 처리됐거나 은행 처리 금액이 우리 금액과 다름. 사람이 확인
        MANUAL_CHECK,
        // 상태 조회 404. 은행이 이 이체번호를 받은 적 없음
        NOT_FOUND,
        // 시간 초과·연결 끊김·5xx·형식 오류. 은행이 처리했는지 모름
        UNKNOWN
    }

    /**
     * 확정 결과면 바뀔 이체 상태, 아니면 null.
     */
    public String confirmedStatus() {
        return switch (kind) {
            case DONE -> PaymentTransfer.DONE;
            case FAILED -> PaymentTransfer.FAILED;
            case MANUAL_CHECK -> PaymentTransfer.MANUAL_CHECK;
            case NOT_FOUND, UNKNOWN -> null;
        };
    }

    public boolean noResponse() {
        return httpStatus == null;
    }
}
