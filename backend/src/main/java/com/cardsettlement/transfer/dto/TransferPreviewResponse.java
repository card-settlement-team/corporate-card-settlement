package com.cardsettlement.transfer.dto;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

import com.cardsettlement.transfer.domain.TransferTarget;

public record TransferPreviewResponse(String billingMonth, BigDecimal totalAmount, List<Item> items) {

    public record Item(String cardCompanyCode, String cardCompanyName, BigDecimal amount, String depositBankCode,
                       String depositAccountNo, String depositHolderName, String transferNo, String transferStatus) {
    }

    public static TransferPreviewResponse of(YearMonth month, List<TransferTarget> targets) {
        BigDecimal total = targets.stream().map(TransferTarget::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Item> items = targets.stream()
                .map(t -> new Item(t.cardCompanyCode(), t.cardCompanyName(), t.amount(), t.depositBankCode(),
                        t.depositAccountNo(), t.depositHolderName(), t.transferNo(), t.transferStatus()))
                .toList();
        return new TransferPreviewResponse(month.toString(), total, items);
    }
}
