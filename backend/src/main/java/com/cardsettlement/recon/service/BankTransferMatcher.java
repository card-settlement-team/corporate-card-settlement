package com.cardsettlement.recon.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import com.cardsettlement.recon.domain.ReconItem;
import com.cardsettlement.recon.domain.TransferRecord;
import com.cardsettlement.recon.domain.TransferReconItem;
import com.cardsettlement.transfer.domain.PaymentTransfer;

/**
 * 이체 대사 비교 규칙. 이체번호로 맞춰 금액, 상태 순으로 봄. 일치 행도 돌려줌.
 */
public final class BankTransferMatcher {

    private BankTransferMatcher() {
    }

    /**
     * 금액이 다르면 AMOUNT_DIFF, 금액이 같고 상태가 다르면 STATUS_DIFF.
     * 우리 쪽 PROCESSING, MANUAL_CHECK가 은행에서 DONE이면 STATUS_DIFF로 드러남. 이체 상태는 바꾸지 않음.
     * 우리에게만 있으면 ONLY_OURS. 단 우리 FAILED는 은행이 처리하지 않아 내역에 없을 수 있어 일치.
     * 은행에만 있으면 상태와 상관없이 ONLY_EXTERNAL.
     */
    public static List<TransferReconItem> compare(List<TransferRecord> ours, List<TransferRecord> bank) {
        Map<String, TransferRecord> oursByNo = byTransferNo(ours);
        Map<String, TransferRecord> bankByNo = byTransferNo(bank);
        TreeSet<String> transferNos = new TreeSet<>(oursByNo.keySet());
        transferNos.addAll(bankByNo.keySet());

        List<TransferReconItem> items = new ArrayList<>();
        for (String transferNo : transferNos) {
            TransferRecord our = oursByNo.get(transferNo);
            TransferRecord external = bankByNo.get(transferNo);
            items.add(TransferReconItem.of(our, external, mismatch(our, external)));
        }
        return items;
    }

    private static String mismatch(TransferRecord our, TransferRecord bank) {
        if (our == null) {
            return ReconItem.ONLY_EXTERNAL;
        }
        if (bank == null) {
            // 400 거절처럼 은행이 처리하지 않은 FAILED는 은행 내역에 없음. 양쪽 모두 돈이 나가지 않음
            return PaymentTransfer.FAILED.equals(our.status()) ? null : ReconItem.ONLY_OURS;
        }
        // 금액이 먼저. 금액과 상태가 같이 틀려도 사유는 금액 차이 하나로 남김
        if (our.amount().compareTo(bank.amount()) != 0) {
            return ReconItem.AMOUNT_DIFF;
        }
        return our.status().equals(bank.status()) ? null : TransferReconItem.STATUS_DIFF;
    }

    private static Map<String, TransferRecord> byTransferNo(List<TransferRecord> records) {
        Map<String, TransferRecord> map = new TreeMap<>();
        for (TransferRecord record : records) {
            if (map.put(record.transferNo(), record) != null) {
                throw new IllegalArgumentException("같은 이체번호가 두 번 있음 " + record.transferNo());
            }
        }
        return map;
    }
}
