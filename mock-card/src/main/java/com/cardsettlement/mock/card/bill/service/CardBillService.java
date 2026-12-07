package com.cardsettlement.mock.card.bill.service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.card.bill.domain.BillTransactionRow;
import com.cardsettlement.mock.card.bill.dto.CardBillDetailResponse;
import com.cardsettlement.mock.card.bill.dto.CardBillResponse;
import com.cardsettlement.mock.card.bill.mapper.CardBillQueryMapper;
import com.cardsettlement.mock.card.common.error.CardApiException;
import com.cardsettlement.mock.card.sim.domain.CardSimMode;
import com.cardsettlement.mock.card.sim.domain.CardSimModeRecord;
import com.cardsettlement.mock.card.sim.service.CardSimModeService;

@Service
public class CardBillService {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String TYPE_APPROVAL = "APPROVAL";
    private static final int MAX_PAGE_SIZE = 1000;

    private final CardBillQueryMapper billQueryMapper;
    private final CardSimModeService simModeService;

    public CardBillService(CardBillQueryMapper billQueryMapper, CardSimModeService simModeService) {
        this.billQueryMapper = billQueryMapper;
        this.simModeService = simModeService;
    }

    /**
     * IF-CARD-002: 월별 카드사 청구 총액·건수 조회.
     * 승인 합계 - 취소 합계, 승인 건수 - 취소 건수.
     */
    @Transactional(readOnly = true)
    public CardBillResponse getBills(String month) {
        YearMonth ym = parseMonth(month);
        List<BillTransactionRow> adjusted = computeAdjustedMonthRows(ym);

        Map<String, CompanyAccumulator> byCompany = new TreeMap<>();
        for (BillTransactionRow row : adjusted) {
            CompanyAccumulator acc = byCompany.computeIfAbsent(row.cardCompanyCode(), k -> new CompanyAccumulator());
            if (TYPE_APPROVAL.equals(row.transactionType())) {
                acc.totalAmount = acc.totalAmount.add(row.totalAmount());
                acc.count += 1;
            } else {
                acc.totalAmount = acc.totalAmount.subtract(row.totalAmount());
                acc.count -= 1;
            }
        }

        List<CardBillResponse.Item> items = new ArrayList<>();
        byCompany.forEach((company, acc) ->
                items.add(new CardBillResponse.Item(company, acc.totalAmount, acc.count)));
        return new CardBillResponse(ym.toString(), items);
    }

    /**
     * IF-CARD-003: 월별·카드사별 청구 상세 조회 (1-based 페이징).
     * getBills와 동일한 조정 결과를 사용해 WRONG_BILL 모드에서도 총액과 상세 합계가 항상 일치한다.
     */
    @Transactional(readOnly = true)
    public CardBillDetailResponse getBillDetails(String month, String cardCompanyCode, int page, int size) {
        YearMonth ym = parseMonth(month);
        if (cardCompanyCode == null || cardCompanyCode.isBlank()) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "cardCompanyCode가 필요합니다.");
        }
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "page는 1 이상, size는 1~1000 범위여야 합니다.");
        }

        String trimmedCompany = cardCompanyCode.trim();
        List<BillTransactionRow> companyRows = computeAdjustedMonthRows(ym).stream()
                .filter(row -> trimmedCompany.equals(row.cardCompanyCode()))
                .toList();

        int fromIndex = (page - 1) * size;
        List<CardBillDetailResponse.Item> pageItems;
        if (fromIndex >= companyRows.size()) {
            pageItems = List.of();
        } else {
            int toIndex = Math.min(fromIndex + size, companyRows.size());
            pageItems = companyRows.subList(fromIndex, toIndex).stream()
                    .map(row -> new CardBillDetailResponse.Item(
                            row.approvalNo(),
                            row.transactionType(),
                            row.transactedAt().withOffsetSameInstant(KST),
                            row.totalAmount()))
                    .toList();
        }

        return new CardBillDetailResponse(ym.toString(), trimmedCompany, companyRows.size(), pageItems);
    }

    /**
     * 원본 DB 행은 절대 수정하지 않고 조회 시점에만 WRONG_BILL 차액을 1회 적용한다.
     * 반복 조회 시 오류가 누적되지 않으며, NORMAL 복귀 시 즉시 원본 금액으로 복원된다.
     */
    private List<BillTransactionRow> computeAdjustedMonthRows(YearMonth ym) {
        OffsetDateTime from = ym.atDay(1).atStartOfDay().atOffset(KST);
        OffsetDateTime to = ym.plusMonths(1).atDay(1).atStartOfDay().atOffset(KST);
        List<BillTransactionRow> rawRows = billQueryMapper.findTransactionsInRange(from, to, null);

        CardSimModeRecord modeRecord = simModeService.currentRecord();
        if (modeRecord.simMode() != CardSimMode.WRONG_BILL
                || modeRecord.diffAmount() == null
                || modeRecord.diffAmount().signum() == 0) {
            return rawRows;
        }

        int targetIndex = resolveWrongBillTargetIndex(rawRows, modeRecord);
        if (targetIndex < 0) {
            return rawRows;
        }

        List<BillTransactionRow> adjusted = new ArrayList<>(rawRows);
        BillTransactionRow target = adjusted.get(targetIndex);
        BigDecimal adjustedAmount = target.totalAmount().add(modeRecord.diffAmount());
        if (adjustedAmount.signum() <= 0) {
            adjustedAmount = BigDecimal.ONE;
        }
        adjusted.set(targetIndex, new BillTransactionRow(
                target.cardCompanyCode(),
                target.approvalNo(),
                target.transactionType(),
                target.transactedAt(),
                adjustedAmount));
        return adjusted;
    }

    private int resolveWrongBillTargetIndex(List<BillTransactionRow> rows, CardSimModeRecord mode) {
        String targetCompany = mode.targetCardCompanyCode();
        String targetApproval = mode.targetApprovalNo();

        for (int i = 0; i < rows.size(); i++) {
            BillTransactionRow row = rows.get(i);
            if (!TYPE_APPROVAL.equals(row.transactionType())) {
                continue;
            }
            boolean companyMatches = targetCompany == null || targetCompany.equals(row.cardCompanyCode());
            boolean approvalMatches = targetApproval == null || targetApproval.equals(row.approvalNo());
            if (companyMatches && approvalMatches) {
                return i;
            }
        }
        return -1;
    }

    private YearMonth parseMonth(String month) {
        if (month == null || !month.matches("\\d{4}-\\d{2}")) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "month는 YYYY-MM 형식이어야 합니다.");
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "유효하지 않은 month 값입니다.");
        }
    }

    private static final class CompanyAccumulator {
        private BigDecimal totalAmount = BigDecimal.ZERO;
        private int count = 0;
    }
}
