package com.cardsettlement.mock.bank.transfer.mapper;

import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.bank.transfer.domain.BankTransferRecord;

@Mapper
public interface BankTransferMapper {

    long nextBankTransactionSeq();

    int insertIgnoreConflict(BankTransferRecord record);

    BankTransferRecord findByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

    BankTransferRecord findByTransferNo(@Param("transferNo") String transferNo);

    List<BankTransferRecord> findByProcessedAtRange(@Param("from") OffsetDateTime from,
                                                    @Param("to") OffsetDateTime to,
                                                    @Param("withdrawAccountNo") String withdrawAccountNo);

    int countByTransferNo(@Param("transferNo") String transferNo);
}
