package com.cardsettlement.mock.card.sim.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.card.sim.dto.CardSimModeRequest;
import com.cardsettlement.mock.card.sim.dto.CardSimModeResponse;
import com.cardsettlement.mock.card.sim.service.CardSimModeService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sim/mode")
public class CardSimModeController {

    private final CardSimModeService simModeService;

    public CardSimModeController(CardSimModeService simModeService) {
        this.simModeService = simModeService;
    }

    @GetMapping
    public CardSimModeResponse getMode() {
        return simModeService.getMode();
    }

    @PostMapping
    public CardSimModeResponse updateMode(@Valid @RequestBody CardSimModeRequest request) {
        return simModeService.updateMode(request);
    }
}
