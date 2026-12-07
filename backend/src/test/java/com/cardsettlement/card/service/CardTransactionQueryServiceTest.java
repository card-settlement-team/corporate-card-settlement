package com.cardsettlement.card.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.card.domain.MyCardTransactionRow;
import com.cardsettlement.card.dto.MyCardTransactionResponse;
import com.cardsettlement.card.mapper.CardTransactionQueryMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;

@ExtendWith(MockitoExtension.class)
class CardTransactionQueryServiceTest {

    @Mock
    CardTransactionQueryMapper mapper;

    @InjectMocks
    CardTransactionQueryService service;

    @Test
    @DisplayName("CARD-001: 거래일 범위를 KST OffsetDateTime으로 변환해 반환한다")
    void listMyTransactionsSuccess() {
        LocalDate from = LocalDate.of(2026, 12, 1);
        LocalDate to = LocalDate.of(2026, 12, 31);
        when(mapper.countMyTransactions(12L, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), false))
                .thenReturn(1L);
        when(mapper.selectMyTransactions(12L, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), false, 0, 20))
                .thenReturn(List.of(new MyCardTransactionRow(
                        301L, "1007", "APPROVAL", "30012345",
                        LocalDateTime.of(2026, 12, 1, 12, 31, 5), "한식당 다온",
                        BigDecimal.valueOf(33000), BigDecimal.valueOf(30000), BigDecimal.valueOf(3000),
                        false, "D110", "영업1팀", null, null)));

        MyCardTransactionResponse result = service.listMyTransactions(12L, from, to, false, 1, 20);

        assertThat(result.totalCount()).isEqualTo(1L);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).transactedAt().toString()).isEqualTo("2026-12-01T12:31:05+09:00");
    }

    @Test
    @DisplayName("CARD-001: from > to 이면 400 INVALID_REQUEST")
    void rejectsInvalidDateRange() {
        assertThatThrownBy(() -> service.listMyTransactions(
                12L, LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1), null, 1, 20))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("to");
                });
        verifyNoMoreInteractions(mapper);
    }
}
