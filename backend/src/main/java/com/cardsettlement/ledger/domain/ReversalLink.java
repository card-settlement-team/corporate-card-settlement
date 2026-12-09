package com.cardsettlement.ledger.domain;

/**
 * 원 전표와 그 반대 분개 한 쌍.
 */
public record ReversalLink(long originalEntryId, long reversalEntryId) {
}
