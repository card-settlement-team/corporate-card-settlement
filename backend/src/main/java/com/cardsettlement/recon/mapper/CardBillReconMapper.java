package com.cardsettlement.recon.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.closing.dto.ClosingStatusResponse.CardBillRecon;
import com.cardsettlement.recon.domain.CardBillLine;
import com.cardsettlement.recon.domain.CardTotal;
import com.cardsettlement.recon.domain.ReconItem;
import com.cardsettlement.recon.domain.ReconResultRow;

@Mapper
public interface CardBillReconMapper {

    List<CardTotal> selectOurTotals(@Param("closingMonth") String closingMonth);

    List<CardBillLine> selectOurLines(@Param("closingMonth") String closingMonth,
                                      @Param("cardCompanyCode") String cardCompanyCode);

    int insertResult(@Param("item") ReconItem item, @Param("closingRunId") long closingRunId,
                     @Param("baseKey") String baseKey, @Param("runNo") int runNo,
                     @Param("reconciledAt") LocalDateTime reconciledAt, @Param("createdBy") String createdBy);

    CardBillRecon selectSummaryCount(@Param("closingRunId") long closingRunId);

    Integer selectLatestRunNo(@Param("baseKey") String baseKey);

    List<ReconResultRow> selectResults(@Param("baseKey") String baseKey, @Param("runNo") int runNo);
}
