package com.cardsettlement.home.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.home.dto.HomeSummaryResponse;
import com.cardsettlement.home.mapper.HomeSummaryMapper;

@ExtendWith(MockitoExtension.class)
class HomeSummaryServiceTest {

    @Mock
    HomeSummaryMapper mapper;

    private HomeSummaryService service;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-07T06:00:00Z"), ClockConfig.ZONE);
        service = new HomeSummaryService(mapper, fixedClock);
    }

    @Test
    @DisplayName("HOME-001: 일반 EMPLOYEE는 결재·재무 항목이 모두 null이다")
    void employeeOnlyReturnsNullForApproverAndFinanceFields() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime nextStart = LocalDateTime.of(2027, 1, 1, 0, 0);
        when(mapper.selectMonthlyUsageAmount(12L, start, nextStart)).thenReturn(BigDecimal.valueOf(182000));
        when(mapper.countUnclaimedTransactions(12L)).thenReturn(3);

        HomeSummaryResponse result = service.summary(12L, false, false);

        assertThat(result.monthlyUsageAmount()).isEqualByComparingTo("182000");
        assertThat(result.unclaimedCount()).isEqualTo(3);
        assertThat(result.pendingApprovalCount()).isNull();
        assertThat(result.closingMonth()).isNull();
        assertThat(result.closingStatus()).isNull();
        assertThat(result.processingTransferCount()).isNull();
        assertThat(result.reconMismatchCount()).isNull();
        verifyNoMoreInteractions(mapper);
    }

    @Test
    @DisplayName("HOME-001: APPROVER·FINANCE는 모든 요약 항목을 반환하고 마감 실행이 없으면 closingStatus=OPEN")
    void approverAndFinanceReturnsFullSummaryWithOpenClosingStatus() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime nextStart = LocalDateTime.of(2027, 1, 1, 0, 0);
        when(mapper.selectMonthlyUsageAmount(2L, start, nextStart)).thenReturn(BigDecimal.ZERO);
        when(mapper.countUnclaimedTransactions(2L)).thenReturn(0);
        when(mapper.countPendingApprovals(2L)).thenReturn(4);
        when(mapper.selectLatestClosingStatus("202611")).thenReturn(null);
        when(mapper.countProcessingTransfers()).thenReturn(2);
        when(mapper.countReconMismatches("202611")).thenReturn(1);

        HomeSummaryResponse result = service.summary(2L, true, true);

        assertThat(result.pendingApprovalCount()).isEqualTo(4);
        assertThat(result.closingMonth()).isEqualTo("2026-11");
        assertThat(result.closingStatus()).isEqualTo("OPEN");
        assertThat(result.processingTransferCount()).isEqualTo(2);
        assertThat(result.reconMismatchCount()).isEqualTo(1);
    }
}
