package com.cardsettlement.card.dto;

import java.time.OffsetDateTime;

/**
 * 카드 내역 수신 결과. receivedCount에는 저장하지 않은 내역(모르는 카드, 금액 오류)도 들어감.
 */
public record CollectResult(
        OffsetDateTime requestedFrom,
        OffsetDateTime requestedTo,
        int receivedCount,
        int savedCount,
        int duplicateCount) {

    public CollectResult add(int received, int saved, int duplicate) {
        return new CollectResult(requestedFrom, requestedTo,
                receivedCount + received, savedCount + saved, duplicateCount + duplicate);
    }
}
