package com.cardsettlement.recon.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.recon.domain.ReconResultRow;
import com.cardsettlement.recon.domain.TransferRecord;
import com.cardsettlement.recon.domain.TransferReconItem;

@Mapper
public interface BankTransferReconMapper {

    List<TransferRecord> selectRequestedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<TransferRecord> selectByTransferNos(@Param("transferNos") Collection<String> transferNos);

    void lockReconResult();

    Integer selectLatestRunNo(@Param("baseKey") String baseKey);

    int insertResult(@Param("item") TransferReconItem item, @Param("baseKey") String baseKey,
                     @Param("runNo") int runNo, @Param("reconciledAt") LocalDateTime reconciledAt,
                     @Param("createdBy") String createdBy);

    List<ReconResultRow> selectResults(@Param("baseKey") String baseKey, @Param("runNo") int runNo);
}
