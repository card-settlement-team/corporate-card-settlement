package com.cardsettlement.ledger.dto;

/**
 * 반대 분개 한 주기 결과. 마감 대기·실패 건은 반대 분개 없이 남아 다음 주기에 다시 찾음.
 */
public record ReversalResult(int createdCount, int waitingForClosingCount, int failedCount) {
}
