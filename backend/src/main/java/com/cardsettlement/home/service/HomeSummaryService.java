package com.cardsettlement.home.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.home.dto.HomeSummaryResponse;
import com.cardsettlement.home.mapper.HomeSummaryMapper;

@Service
public class HomeSummaryService {

    private static final DateTimeFormatter MONTH_DB = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String OPEN = "OPEN";

    private final HomeSummaryMapper homeSummaryMapper;
    private final Clock clock;

    public HomeSummaryService(HomeSummaryMapper homeSummaryMapper, Clock clock) {
        this.homeSummaryMapper = homeSummaryMapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public HomeSummaryResponse summary(long memberId, boolean isApprover, boolean isFinance) {
        YearMonth currentMonth = YearMonth.now(clock);
        LocalDateTime monthStart = currentMonth.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = currentMonth.plusMonths(1).atDay(1).atStartOfDay();

        BigDecimal monthlyUsageAmount = homeSummaryMapper.selectMonthlyUsageAmount(memberId, monthStart, nextMonthStart);
        if (monthlyUsageAmount == null) {
            monthlyUsageAmount = BigDecimal.ZERO;
        }
        int unclaimedCount = homeSummaryMapper.countUnclaimedTransactions(memberId);

        Integer pendingApprovalCount = isApprover
                ? homeSummaryMapper.countPendingApprovals(memberId)
                : null;

        String closingMonth = null;
        String closingStatus = null;
        Integer processingTransferCount = null;
        Integer reconMismatchCount = null;

        if (isFinance) {
            YearMonth targetMonth = currentMonth.minusMonths(1);
            String targetMonthDb = targetMonth.format(MONTH_DB);
            closingMonth = targetMonth.toString();
            String latestStatus = homeSummaryMapper.selectLatestClosingStatus(targetMonthDb);
            closingStatus = latestStatus == null ? OPEN : latestStatus;
            processingTransferCount = homeSummaryMapper.countProcessingTransfers();
            reconMismatchCount = homeSummaryMapper.countReconMismatches(targetMonthDb);
        }

        return new HomeSummaryResponse(
                monthlyUsageAmount,
                unclaimedCount,
                pendingApprovalCount,
                closingMonth,
                closingStatus,
                processingTransferCount,
                reconMismatchCount);
    }
}
