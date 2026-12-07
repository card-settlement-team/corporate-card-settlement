package com.cardsettlement.mock.bank.transfer.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;

final class RequestHasher {

    private RequestHasher() {
    }

    static String hash(BankTransferRequest request) {
        String normalizedAmount = request.amount().stripTrailingZeros().toPlainString();
        String canonical = String.join("|",
                safe(request.transferNo()),
                safe(request.withdrawBankCode()),
                safe(request.withdrawAccountNo()),
                safe(request.depositBankCode()),
                safe(request.depositAccountNo()),
                safe(request.depositHolderName()),
                normalizedAmount,
                safe(request.memo()));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
