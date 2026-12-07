package com.cardsettlement.mock.card.transaction.domain;

public record CardRecord(
        Long cardId,
        String cardCompanyCode,
        String cardCompanyName,
        String cardRefNo,
        String cardNoLast4,
        String holderName,
        String useYn) {
}
