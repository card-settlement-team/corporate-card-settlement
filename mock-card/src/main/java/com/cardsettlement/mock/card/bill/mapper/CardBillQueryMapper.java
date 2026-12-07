package com.cardsettlement.mock.card.bill.mapper;

import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.card.bill.domain.BillTransactionRow;

@Mapper
public interface CardBillQueryMapper {

    List<BillTransactionRow> findTransactionsInRange(@Param("from") OffsetDateTime from,
                                                     @Param("to") OffsetDateTime to,
                                                     @Param("cardCompanyCode") String cardCompanyCode);
}
