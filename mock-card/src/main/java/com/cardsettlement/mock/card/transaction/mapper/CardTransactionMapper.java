package com.cardsettlement.mock.card.transaction.mapper;

import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.card.transaction.domain.CardRecord;
import com.cardsettlement.mock.card.transaction.domain.CardTransactionRecord;
import com.cardsettlement.mock.card.transaction.domain.RecentApprovalRow;

@Mapper
public interface CardTransactionMapper {

    long nextApprovalSeq();

    CardRecord findActiveCard(@Param("cardCompanyCode") String cardCompanyCode,
                              @Param("cardRefNo") String cardRefNo);

    CardRecord findActiveCardByRefNo(@Param("cardRefNo") String cardRefNo);

    List<CardRecord> findCards(@Param("cardCompanyCode") String cardCompanyCode);

    int insertIgnoreConflict(CardTransactionRecord record);

    CardTransactionRecord findByKey(@Param("cardCompanyCode") String cardCompanyCode,
                                    @Param("approvalNo") String approvalNo,
                                    @Param("transactionType") String transactionType);

    List<CardTransactionRecord> findByRegisteredAtRange(@Param("from") OffsetDateTime from,
                                                        @Param("to") OffsetDateTime to);

    List<CardTransactionRecord> findRecentUncanceledApprovals(@Param("cardCompanyCode") String cardCompanyCode,
                                                              @Param("cardRefNo") String cardRefNo,
                                                              @Param("limit") int limit);

    int countByKey(@Param("cardCompanyCode") String cardCompanyCode,
                   @Param("approvalNo") String approvalNo,
                   @Param("transactionType") String transactionType);
}
