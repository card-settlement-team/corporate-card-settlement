package com.cardsettlement.home.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface HomeSummaryMapper {

    BigDecimal selectMonthlyUsageAmount(@Param("memberId") long memberId,
                                        @Param("fromAt") LocalDateTime fromAt,
                                        @Param("toExclusiveAt") LocalDateTime toExclusiveAt);

    int countUnclaimedTransactions(@Param("memberId") long memberId);

    int countPendingApprovals(@Param("memberId") long memberId);

    String selectLatestClosingStatus(@Param("closingMonth") String closingMonth);

    int countProcessingTransfers();

    int countReconMismatches(@Param("closingMonth") String closingMonth);
}
