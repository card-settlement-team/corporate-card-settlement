package com.cardsettlement.transfer.dto;

import java.util.List;

public record TransferExecuteResponse(String billingMonth, List<TransferItemResponse> transfers) {
}
