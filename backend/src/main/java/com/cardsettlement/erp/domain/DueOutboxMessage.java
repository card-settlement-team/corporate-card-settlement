package com.cardsettlement.erp.domain;

/**
 * 이번 주기에 보낼 아웃박스 행. payload는 아웃박스를 넣을 때 만든 IF-ERP-001 요청 JSON.
 */
public record DueOutboxMessage(
        long outboxMessageId,
        String entryNo,
        String payload,
        int retryCount) {
}
