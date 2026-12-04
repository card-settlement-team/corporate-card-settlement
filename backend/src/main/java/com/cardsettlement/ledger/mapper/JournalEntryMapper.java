package com.cardsettlement.ledger.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.domain.JournalLine;

@Mapper
public interface JournalEntryMapper {

    void lockForEntryCreation();

    String selectClosingStatus(@Param("closingMonth") String closingMonth);

    long nextJournalEntryId();

    int insertEntry(JournalEntry entry);

    int insertLine(JournalLine line);
}
