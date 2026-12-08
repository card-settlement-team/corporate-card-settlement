package com.cardsettlement.home.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.home.dto.HomeSummaryResponse;
import com.cardsettlement.home.service.HomeSummaryService;

@RestController
@RequestMapping("/api/home")
public class HomeController {

    private final HomeSummaryService homeSummaryService;

    public HomeController(HomeSummaryService homeSummaryService) {
        this.homeSummaryService = homeSummaryService;
    }

    @GetMapping("/summary")
    public HomeSummaryResponse summary(@AuthenticationPrincipal LoginMember loginMember) {
        boolean isApprover = loginMember.roles().contains("APPROVER");
        boolean isFinance = loginMember.roles().contains("FINANCE");
        return homeSummaryService.summary(loginMember.memberId(), isApprover, isFinance);
    }
}
