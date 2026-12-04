package com.cardsettlement.closing.domain;

import java.math.BigDecimal;

/**
 * 배부 대상 전표 하나. 대상 금액은 비용 계정 줄의 차변 - 대변이라 반대 분개는 음수.
 */
public record AllocationTarget(long journalEntryId, long sourceClaimId, BigDecimal baseAmount) {
}
