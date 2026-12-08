package com.cardsettlement.transfer.dto;

import java.util.List;

import com.cardsettlement.transfer.domain.PaymentTransfer;

/**
 * processingCount는 아직 결과를 모르는 이체(REQUESTED + PROCESSING) 수. 화면은 0이 될 때까지 3초마다 조회.
 */
public record TransferListResponse(List<TransferItemResponse> items, int processingCount) {

    public static TransferListResponse of(List<PaymentTransfer> transfers, String loginId) {
        int processing = (int) transfers.stream()
                .filter(t -> PaymentTransfer.REQUESTED.equals(t.transferStatus())
                        || PaymentTransfer.PROCESSING.equals(t.transferStatus()))
                .count();
        List<TransferItemResponse> items = transfers.stream().map(t -> TransferItemResponse.of(t, loginId)).toList();
        return new TransferListResponse(items, processing);
    }
}
