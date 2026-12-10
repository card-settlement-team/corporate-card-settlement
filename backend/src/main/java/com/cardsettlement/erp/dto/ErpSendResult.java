package com.cardsettlement.erp.dto;

/**
 * 전송 주기 한 번의 결과. 보낸 건수, 재시도 대기로 둔 건수, ERP 무응답으로 이번 주기에 보내지 않은 건수.
 */
public record ErpSendResult(int sent, int retryWait, int deferred) {
}
