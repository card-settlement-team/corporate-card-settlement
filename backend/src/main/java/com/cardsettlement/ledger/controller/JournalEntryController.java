package com.cardsettlement.ledger.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.ledger.dto.JournalEntryDetailResponse;
import com.cardsettlement.ledger.dto.JournalEntryListResponse;
import com.cardsettlement.ledger.service.JournalEntryQueryService;

@RestController
@RequestMapping("/api/journal-entries")
public class JournalEntryController {

    private final JournalEntryQueryService journalEntryQueryService;

    public JournalEntryController(JournalEntryQueryService journalEntryQueryService) {
        this.journalEntryQueryService = journalEntryQueryService;
    }

    @GetMapping
    public JournalEntryListResponse list(@RequestParam String month,
                                         @RequestParam(required = false) String entryType,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        return journalEntryQueryService.list(month, entryType, page, size);
    }

    @GetMapping("/{journalEntryId}")
    public JournalEntryDetailResponse detail(@PathVariable long journalEntryId) {
        return journalEntryQueryService.detail(journalEntryId);
    }
}
