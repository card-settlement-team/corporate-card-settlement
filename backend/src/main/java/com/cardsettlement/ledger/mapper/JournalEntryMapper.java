package com.cardsettlement.ledger.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.JournalLine;
import com.cardsettlement.ledger.domain.PendingCancel;

@Mapper
public interface JournalEntryMapper {

    void lockForEntryCreation();

    String selectClosingStatus(@Param("closingMonth") String closingMonth);

    long nextJournalEntryId();

    int insertEntry(JournalEntry entry);

    int insertLine(JournalLine line);

    List<PendingCancel> selectPendingCancels();

    List<JournalLine> selectLinesOfTransaction(@Param("journalEntryId") long journalEntryId,
                                               @Param("cardTransactionId") long cardTransactionId);
}
