package com.cardsettlement.closing.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.closing.dto.AllocationResultResponse;
import com.cardsettlement.closing.dto.ClosingStatusResponse;
import com.cardsettlement.closing.service.MonthlyClosingService;

@RestController
@RequestMapping("/api/closings")
public class ClosingController {

    private final MonthlyClosingService monthlyClosingService;

    public ClosingController(MonthlyClosingService monthlyClosingService) {
        this.monthlyClosingService = monthlyClosingService;
    }

    @PostMapping("/{month}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ClosingStatusResponse start(@PathVariable String month,
                                      @AuthenticationPrincipal LoginMember loginMember) {
        return monthlyClosingService.start(month, loginMember.loginId());
    }

    @GetMapping("/{month}")
    public ClosingStatusResponse status(@PathVariable String month) {
        return monthlyClosingService.status(month);
    }

    @GetMapping("/{month}/allocations")
    public AllocationResultResponse allocations(@PathVariable String month,
                                                @RequestParam(required = false) String departmentCode,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return monthlyClosingService.allocations(month, departmentCode, page, size);
    }
}
