package com.cardsettlement.mock.bank.transfer.domain;

public record TransferOutcome(BankTransferRecord record, boolean replayed) {
}
