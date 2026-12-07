package com.cardsettlement.mock.bank.sim.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.bank.sim.dto.SimModeRequest;
import com.cardsettlement.mock.bank.sim.dto.SimModeResponse;
import com.cardsettlement.mock.bank.sim.service.SimModeService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sim/mode")
public class SimModeController {

    private final SimModeService simModeService;

    public SimModeController(SimModeService simModeService) {
        this.simModeService = simModeService;
    }

    @GetMapping
    public SimModeResponse getMode() {
        return simModeService.getMode();
    }

    @PostMapping
    public SimModeResponse updateMode(@Valid @RequestBody SimModeRequest request) {
        return simModeService.updateMode(request);
    }
}
