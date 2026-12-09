package com.cardsettlement.mock.erp.journal.mapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.erp.journal.domain.ErpJournalRecord;

@Mapper
public interface ErpJournalMapper {

    int insertJournal(
            @Param("entryNo") String entryNo,
            @Param("entryType") String entryType,
            @Param("entryDate") LocalDate entryDate,
            @Param("accountingMonth") String accountingMonth,
            @Param("originalEntryNo") String originalEntryNo,
            @Param("payload") String payload,
            @Param("requestHash") String requestHash,
            @Param("receivedAt") OffsetDateTime receivedAt);

    ErpJournalRecord findByEntryNo(@Param("entryNo") String entryNo);

    int incrementRequestCount(@Param("entryNo") String entryNo);

    List<ErpJournalRecord> findAllForSim(@Param("entryNo") String entryNo);
}
