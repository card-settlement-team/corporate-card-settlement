package com.cardsettlement.card.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.card.domain.MyCardTransactionRow;

@Mapper
public interface CardTransactionQueryMapper {

    long countMyTransactions(@Param("memberId") long memberId,
                             @Param("fromAt") LocalDateTime fromAt,
                             @Param("toExclusiveAt") LocalDateTime toExclusiveAt,
                             @Param("claimed") Boolean claimed);

    List<MyCardTransactionRow> selectMyTransactions(@Param("memberId") long memberId,
                                                    @Param("fromAt") LocalDateTime fromAt,
                                                    @Param("toExclusiveAt") LocalDateTime toExclusiveAt,
                                                    @Param("claimed") Boolean claimed,
                                                    @Param("offset") int offset,
                                                    @Param("size") int size);
}
