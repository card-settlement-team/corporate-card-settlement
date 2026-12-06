package com.cardsettlement.closing.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 서버 기동 때 중단된 마감을 이어서 돌림. 테스트에서는 closing.resume-on-startup=false로 끔.
 */
@Component
@ConditionalOnProperty(name = "closing.resume-on-startup", havingValue = "true", matchIfMissing = true)
public class ClosingResumeRunner {

    private final MonthlyClosingService monthlyClosingService;

    public ClosingResumeRunner(MonthlyClosingService monthlyClosingService) {
        this.monthlyClosingService = monthlyClosingService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        monthlyClosingService.resumeStoppedRuns();
    }
}
