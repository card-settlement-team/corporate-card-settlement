package com.cardsettlement.recon.mapper;

import java.util.List;
import java.util.Set;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.recon.domain.CardBill;
import com.cardsettlement.recon.domain.CardTotal;

@Mapper
public interface CardBillMapper {

    List<CardTotal> selectByRun(@Param("closingRunId") long closingRunId);

    Set<String> selectCardCompanyCodes();

    int insert(CardBill cardBill);
}
