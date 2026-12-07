package com.cardsettlement.mock.bank.transfer.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.bank.transfer.domain.BankTransferRecord;

@Mapper
public interface BankTransferMapper {

    long nextBankTransactionSeq();

    int insertIgnoreConflict(BankTransferRecord record);

    BankTransferRecord findByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

    BankTransferRecord findByTransferNo(@Param("transferNo") String transferNo);

    int countByTransferNo(@Param("transferNo") String transferNo);
}
