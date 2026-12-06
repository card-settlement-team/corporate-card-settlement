package com.cardsettlement.recon.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cardsettlement.recon.domain.CardBillLine;
import com.cardsettlement.recon.domain.CardTotal;
import com.cardsettlement.recon.domain.ReconItem;

/**
 * 청구 대사 비교 규칙. 우리 쪽은 귀속월 미지급금, 카드사 쪽은 이용월 청구액.
 */
public final class CardBillMatcher {

    private CardBillMatcher() {
    }

    /**
     * 카드사별 총액·건수 비교. 금액이 다르면 AMOUNT_DIFF, 금액이 같고 건수가 다르면 COUNT_DIFF.
     * 한쪽에만 있는 카드사는 있는 쪽이 0원·0건이 아니면 ONLY_OURS·ONLY_EXTERNAL. 일치 행도 돌려줌.
     */
    public static List<ReconItem> compareTotals(List<CardTotal> ours, List<CardTotal> bills) {
        Map<String, CardTotal> oursByCompany = byKey(ours, CardTotal::cardCompanyCode);
        Map<String, CardTotal> billsByCompany = byKey(bills, CardTotal::cardCompanyCode);
        TreeSet<String> companies = new TreeSet<>(oursByCompany.keySet());
        companies.addAll(billsByCompany.keySet());

        List<ReconItem> items = new ArrayList<>();
        for (String company : companies) {
            CardTotal our = oursByCompany.get(company);
            CardTotal bill = billsByCompany.get(company);
            items.add(ReconItem.summary(company, our, bill, totalMismatch(our, bill)));
        }
        return items;
    }

    /**
     * 건별 비교. 키는 (승인번호, 승인·취소 구분). 원인 거래를 찾는 용도라 불일치만 돌려줌.
     * 같은 키가 여러 줄이면 금액을 더해 비교. 카드사가 한 거래를 두 번 청구하면 AMOUNT_DIFF로 드러남.
     */
    public static List<ReconItem> compareLines(List<CardBillLine> ours, List<CardBillLine> billed) {
        Map<String, CardBillLine> oursByKey = sumByKey(ours);
        Map<String, CardBillLine> billedByKey = sumByKey(billed);
        TreeSet<String> keys = new TreeSet<>(oursByKey.keySet());
        keys.addAll(billedByKey.keySet());

        List<ReconItem> items = new ArrayList<>();
        for (String k : keys) {
            CardBillLine our = oursByKey.get(k);
            CardBillLine bill = billedByKey.get(k);
            String reason = our == null ? ReconItem.ONLY_EXTERNAL
                    : bill == null ? ReconItem.ONLY_OURS
                    : our.amount().compareTo(bill.amount()) != 0 ? ReconItem.AMOUNT_DIFF
                    : null;
            if (reason != null) {
                items.add(ReconItem.detail(our, bill, reason));
            }
        }
        return items;
    }

    private static String totalMismatch(CardTotal our, CardTotal bill) {
        if (our == null) {
            return isZero(bill) ? null : ReconItem.ONLY_EXTERNAL;
        }
        if (bill == null) {
            // 승인 뒤 전액 취소만 있는 카드사는 순액 0원·0건이라 카드사가 청구 행을 안 줄 수 있음
            return isZero(our) ? null : ReconItem.ONLY_OURS;
        }
        // 금액이 먼저. 금액과 건수가 같이 틀려도 사유는 금액 차이 하나로 남김
        if (our.amount().compareTo(bill.amount()) != 0) {
            return ReconItem.AMOUNT_DIFF;
        }
        return our.count() != bill.count() ? ReconItem.COUNT_DIFF : null;
    }

    private static boolean isZero(CardTotal total) {
        return total.amount().signum() == 0 && total.count() == 0;
    }

    private static Map<String, CardBillLine> sumByKey(List<CardBillLine> lines) {
        return lines.stream().collect(Collectors.toMap(line -> line.approvalNo() + "|" + line.transactionType(),
                Function.identity(),
                (a, b) -> new CardBillLine(a.cardCompanyCode(), a.approvalNo(), a.transactionType(),
                        a.amount().add(b.amount())),
                TreeMap::new));
    }

    private static <T> Map<String, T> byKey(List<T> rows, Function<T, String> key) {
        return rows.stream().collect(Collectors.toMap(key, Function.identity(), (a, b) -> {
            throw new IllegalStateException("같은 대사 키가 두 번 옴 " + key.apply(a));
        }, TreeMap::new));
    }
}
