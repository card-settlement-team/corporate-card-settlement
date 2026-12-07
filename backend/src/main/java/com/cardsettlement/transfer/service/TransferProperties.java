package com.cardsettlement.transfer.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 회사 출금 계좌. 이체할 때 payment_transfer에 복사해 이체 당시 값을 남김.
 */
@ConfigurationProperties(prefix = "transfer")
public record TransferProperties(String withdrawBankCode, String withdrawAccountNo) {
}
