package com.cardsettlement.recon.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.closing.domain.ClosingRun;
import com.cardsettlement.closing.mapper.ClosingRunMapper;
import com.cardsettlement.closing.service.MonthlyClosingService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.recon.domain.CardBill;
import com.cardsettlement.recon.domain.CardBillLine;
import com.cardsettlement.recon.domain.CardTotal;
import com.cardsettlement.recon.domain.ReconItem;
import com.cardsettlement.recon.domain.ReconResultRow;
import com.cardsettlement.recon.dto.CardBillDetailResponse;
import com.cardsettlement.recon.dto.CardBillResponse;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.recon.mapper.CardBillMapper;
import com.cardsettlement.recon.mapper.CardBillReconMapper;

/**
 * 카드사 청구 대사와 마감 확정. 배부가 끝난 마감 실행을 카드사 청구액과 맞춰 CONFIRMED 또는 MISMATCH로 끝냄.
 * 카드사 호출은 DB 트랜잭션 밖에서 하고, 대사 결과 저장과 상태 변경은 한 트랜잭션.
 */
@Service
public class CardBillReconService {

    private static final Logger log = LoggerFactory.getLogger(CardBillReconService.class);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String BATCH = "BATCH";
    private static final int DETAIL_PAGE_SIZE = 1000;
    private static final int DETAIL_MAX_PAGES = 1000;
    private static final Set<String> TRANSACTION_TYPES = Set.of("APPROVAL", "CANCEL");

    private final ClosingRunMapper closingRunMapper;
    private final CardBillMapper cardBillMapper;
    private final CardBillReconMapper reconMapper;
    private final ExternalCallClient externalCallClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public CardBillReconService(ClosingRunMapper closingRunMapper, CardBillMapper cardBillMapper,
                                CardBillReconMapper reconMapper, ExternalCallClient externalCallClient,
                                PlatformTransactionManager transactionManager, Clock clock) {
        this.closingRunMapper = closingRunMapper;
        this.cardBillMapper = cardBillMapper;
        this.reconMapper = reconMapper;
        this.externalCallClient = externalCallClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * 카드사별 총액·건수(SUMMARY)가 모두 맞고 귀속월 전표가 모두 배부됐으면 CONFIRMED, 아니면 MISMATCH.
     * 불일치한 카드사만 청구 명세로 건별(DETAIL) 원인 거래를 남김. 확정 판단에는 쓰지 않음.
     * 청구 내역을 받지 못하거나 검증에 걸리면 예외로 끝나 실행은 CLOSING으로 남음(청구액 없이 확정하지 않음).
     */
    public String reconcile(long closingRunId) {
        // DB 읽기·쓰기는 짧은 트랜잭션으로 끊음. 카드사 응답을 기다리는 동안 커넥션을 쥐고 있지 않음
        ClosingRun run = transactionTemplate.execute(status -> closingRunMapper.selectRun(closingRunId));
        if (!run.isClosing()) {
            return run.runStatus();
        }
        YearMonth month = YearMonth.parse(run.closingMonth(), MONTH);

        List<CardTotal> bills = receivedBills(run, month);
        List<CardTotal> ours = transactionTemplate.execute(status -> reconMapper.selectOurTotals(run.closingMonth()));
        List<ReconItem> summary = CardBillMatcher.compareTotals(ours, bills);
        List<ReconItem> details = new ArrayList<>();
        for (ReconItem item : summary) {
            if (!item.matched()) {
                details.addAll(detailsOf(run.closingMonth(), month, item.cardCompanyCode()));
            }
        }

        String result = transactionTemplate.execute(status -> finish(run, summary, details));
        log.info("청구 대사 종료 closingRunId={} 마감월={} 결과={} 카드사={} 불일치 거래={}",
                closingRunId, run.closingMonth(), result, summary.size(), details.size());
        return result;
    }

    public ReconResultResponse result(String month, Integer runNo) {
        YearMonth closingMonth = MonthlyClosingService.parseMonth(month);
        String baseKey = closingMonth.format(MONTH);
        Integer targetRunNo = runNo != null ? runNo : reconMapper.selectLatestRunNo(baseKey);
        List<ReconResultRow> rows = targetRunNo == null ? List.of() : reconMapper.selectResults(baseKey, targetRunNo);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.RECON_RESULT_NOT_FOUND);
        }
        return ReconResultResponse.ofCardBill(closingMonth, rows);
    }

    private String finish(ClosingRun run, List<ReconItem> summary, List<ReconItem> details) {
        // 배부 전표 수 재확인. 마감 시작 락이 지켜지면 0건이고, 아니면 배부에서 빠진 전표가 있는 것
        int unallocated = closingRunMapper.countUnallocatedEntries(run.closingMonth());
        boolean allMatched = summary.stream().allMatch(ReconItem::matched);
        String result = allMatched && unallocated == 0 ? ClosingRun.CONFIRMED : ClosingRun.MISMATCH;
        if (unallocated > 0) {
            log.warn("배부되지 않은 전표 있음 closingRunId={} 건수={}", run.closingRunId(), unallocated);
        }

        // CLOSING일 때만 바꿈. 이 UPDATE가 실행 행을 잠가 같은 실행의 대사가 두 번 저장되지 않음
        LocalDateTime reconciledAt = now();
        int updated = closingRunMapper.finishRun(run.closingRunId(), result, reconciledAt, BATCH);
        if (updated != 1) {
            throw new IllegalStateException("마감 중인 실행이 아님 closingRunId=" + run.closingRunId());
        }
        for (ReconItem item : summary) {
            reconMapper.insertResult(item, run.closingRunId(), run.closingMonth(), run.runNo(), reconciledAt, BATCH);
        }
        for (ReconItem item : details) {
            reconMapper.insertResult(item, run.closingRunId(), run.closingMonth(), run.runNo(), reconciledAt, BATCH);
        }
        return result;
    }

    /**
     * 이 실행에서 이미 받아 저장한 청구 내역이 있으면 그대로 씀(재시작). 없으면 카드사에서 받아 검증한 뒤 한 번에 저장.
     */
    private List<CardTotal> receivedBills(ClosingRun run, YearMonth month) {
        List<CardTotal> saved = transactionTemplate.execute(status -> cardBillMapper.selectByRun(run.closingRunId()));
        if (!saved.isEmpty()) {
            return saved;
        }
        // 트랜잭션 밖에서 호출. 시간 초과·5xx면 예외 → 배치 실패, 실행은 CLOSING 유지
        CardBillResponse response = externalCallClient.get(ExternalSystem.CARD, "/bills?month={month}",
                CardBillResponse.class, month.toString());
        LocalDateTime receivedAt = now();
        return transactionTemplate.execute(status -> {
            List<CardTotal> bills = validatedBills(response, month, cardBillMapper.selectCardCompanyCodes());
            // 카드사 원본은 수정 불가 테이블에 쌓음. 확정 때 무엇과 비교했는지 남음
            bills.forEach(bill -> cardBillMapper.insert(new CardBill(run.closingRunId(), bill.cardCompanyCode(),
                    run.closingMonth(), bill.amount(), bill.count(), receivedAt, BATCH)));
            return bills;
        });
    }

    /**
     * 청구 내역 수신 검증. 요청한 달, 카드사 코드(빈 값·중복·미등록), 금액·건수 누락, 원 미만 금액이면 거부.
     * 거부하면 저장하지 않고 배치 실패. 틀린 청구액으로 확정·이체되지 않게 함.
     */
    static List<CardTotal> validatedBills(CardBillResponse response, YearMonth month, Set<String> knownCompanies) {
        if (response == null || response.items() == null || !month.toString().equals(response.month())) {
            throw rejected(month, "응답 월 불일치 또는 본문 없음 month=" + (response == null ? null : response.month()));
        }
        Set<String> seen = new HashSet<>();
        List<CardTotal> bills = new ArrayList<>();
        for (CardBillResponse.Item item : response.items()) {
            String company = item.cardCompanyCode();
            if (company == null || company.isBlank() || !seen.add(company)) {
                throw rejected(month, "카드사 코드 없음 또는 중복 " + company);
            }
            if (!knownCompanies.contains(company)) {
                throw rejected(month, "등록되지 않은 카드사 " + company);
            }
            if (item.billTotalAmount() == null || item.billCount() == null) {
                throw rejected(month, "청구 총액·건수 누락 " + company);
            }
            // 원 단위 정수만. 소수가 오면 반올림하지 않고 거부
            if (item.billTotalAmount().stripTrailingZeros().scale() > 0) {
                throw rejected(month, "원 미만 청구 총액 " + company + " " + item.billTotalAmount());
            }
            bills.add(new CardTotal(company, item.billTotalAmount(), item.billCount()));
        }
        return bills;
    }

    private static IllegalStateException rejected(YearMonth month, String reason) {
        return new IllegalStateException("카드사 청구 내역 거부 마감월=" + month + " " + reason);
    }

    private List<ReconItem> detailsOf(String closingMonth, YearMonth month, String cardCompanyCode) {
        try {
            List<CardBillLine> billed = billedLines(month, cardCompanyCode);
            List<CardBillLine> ours = transactionTemplate.execute(
                    status -> reconMapper.selectOurLines(closingMonth, cardCompanyCode));
            return CardBillMatcher.compareLines(ours, billed);
        } catch (RuntimeException e) {
            // 명세는 원인 거래 찾기용. 호출 실패·형식 오류여도 총액 불일치(MISMATCH) 판정은 그대로 진행
            log.warn("청구 명세 대사 생략 마감월={} 카드사={}", closingMonth, cardCompanyCode, e);
            return List.of();
        }
    }

    /**
     * 명세를 1000건씩 받음. 첫 응답의 전체 건수로 마지막 페이지를 정해, 카드사가 같은 페이지를 계속 줘도 끝남.
     * 페이지가 상한(1000쪽)을 넘거나 받은 건수가 전체 건수와 다르면 일부만 비교하지 않고 거부.
     */
    private List<CardBillLine> billedLines(YearMonth month, String cardCompanyCode) {
        List<CardBillLine> lines = new ArrayList<>();
        int lastPage = 1;
        Integer totalCount = null;
        for (int page = 1; page <= lastPage; page++) {
            CardBillDetailResponse response = externalCallClient.get(ExternalSystem.CARD,
                    "/bills/details?month={month}&cardCompanyCode={code}&page={page}&size={size}",
                    CardBillDetailResponse.class, month.toString(), cardCompanyCode, page, DETAIL_PAGE_SIZE);
            if (response == null || response.totalCount() == null || response.items() == null
                    || !cardCompanyCode.equals(response.cardCompanyCode())) {
                throw new IllegalStateException("청구 명세 형식 오류 카드사=" + cardCompanyCode + " page=" + page);
            }
            if (totalCount == null) {
                totalCount = response.totalCount();
                lastPage = Math.max(1, (totalCount + DETAIL_PAGE_SIZE - 1) / DETAIL_PAGE_SIZE);
                if (lastPage > DETAIL_MAX_PAGES) {
                    throw new IllegalStateException("청구 명세 페이지 상한 초과 카드사=" + cardCompanyCode
                            + " 전체=" + totalCount);
                }
            }
            for (CardBillDetailResponse.Item item : response.items()) {
                if (item.approvalNo() == null || item.billedAmount() == null
                        || !TRANSACTION_TYPES.contains(item.transactionType())) {
                    throw new IllegalStateException("청구 명세 형식 오류 카드사=" + cardCompanyCode + " " + item);
                }
                lines.add(new CardBillLine(cardCompanyCode, item.approvalNo(), item.transactionType(),
                        item.billedAmount()));
            }
        }
        if (lines.size() != totalCount) {
            throw new IllegalStateException("청구 명세 건수 불일치 카드사=" + cardCompanyCode
                    + " 전체=" + totalCount + " 받음=" + lines.size());
        }
        return lines;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
