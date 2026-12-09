package com.cardsettlement.ledger.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.ledger.domain.JournalEntrySummary;
import com.cardsettlement.ledger.domain.ReversalLink;
import com.cardsettlement.ledger.dto.JournalEntryDetailResponse;

@Mapper
public interface JournalEntryQueryMapper {

    long countEntries(@Param("accountingMonth") String accountingMonth, @Param("entryType") String entryType);

    List<JournalEntrySummary> selectEntries(@Param("accountingMonth") String accountingMonth,
                                            @Param("entryType") String entryType,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit);

    JournalEntrySummary selectEntry(@Param("journalEntryId") long journalEntryId);

    List<JournalEntryDetailResponse.Line> selectLines(@Param("journalEntryId") long journalEntryId);

    List<ReversalLink> selectReversalLinks(@Param("originalEntryIds") List<Long> originalEntryIds);
}
