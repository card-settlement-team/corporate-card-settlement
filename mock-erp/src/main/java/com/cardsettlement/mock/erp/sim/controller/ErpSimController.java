package com.cardsettlement.mock.erp.sim.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.erp.journal.dto.SimErpJournalListResponse;
import com.cardsettlement.mock.erp.journal.service.ErpJournalService;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeRequest;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeResponse;
import com.cardsettlement.mock.erp.sim.service.ErpSimModeService;

import jakarta.validation.Valid;

/**
 * IF-SIM-001 (GET/POST /sim/mode) 및 IF-SIM-005 (GET /sim/journals).
 */
@RestController
@RequestMapping("/sim")
public class ErpSimController {

    private final ErpSimModeService simModeService;
    private final ErpJournalService journalService;

    public ErpSimController(ErpSimModeService simModeService, ErpJournalService journalService) {
        this.simModeService = simModeService;
        this.journalService = journalService;
    }

    @GetMapping("/mode")
    public ErpSimModeResponse getMode() {
        return simModeService.getCurrentMode();
    }

    @PostMapping("/mode")
    public ErpSimModeResponse updateMode(@Valid @RequestBody ErpSimModeRequest request) {
        return simModeService.updateMode(request);
    }

    @GetMapping("/journals")
    public SimErpJournalListResponse listJournals(@RequestParam(required = false) String entryNo) {
        return journalService.listJournalsForSim(entryNo);
    }
}
