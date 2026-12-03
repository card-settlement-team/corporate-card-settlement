package com.cardsettlement.card.mapper;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.card.domain.CardTransaction;

@Mapper
public interface CardTransactionMapper {

    LocalDateTime selectMaxRegisteredAt();

    Long selectCardId(@Param("cardCompanyCode") String cardCompanyCode, @Param("cardRefNo") String cardRefNo);

    int insert(CardTransaction cardTransaction);
}
