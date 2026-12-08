package com.cardsettlement.transfer.dto;

import java.util.List;

public record TransferRegisterResponse(String billingMonth, List<TransferItemResponse> transfers) {
}
