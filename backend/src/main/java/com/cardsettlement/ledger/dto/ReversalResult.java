package com.cardsettlement.ledger.dto;

/**
 * 반대 분개 한 주기 결과. 대기(마감 중, 예산 행 락 대기 초과)·실패 건은 반대 분개 없이 남아 다음 주기에 다시 찾음.
 */
public record ReversalResult(int createdCount, int waitingCount, int failedCount) {
}
