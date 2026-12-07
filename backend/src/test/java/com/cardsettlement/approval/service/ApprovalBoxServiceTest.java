package com.cardsettlement.approval.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.approval.domain.ApprovalBoxRow;
import com.cardsettlement.approval.dto.ApprovalBoxResponse;
import com.cardsettlement.approval.mapper.ApprovalBoxMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;

@ExtendWith(MockitoExtension.class)
class ApprovalBoxServiceTest {

    @Mock
    ApprovalBoxMapper mapper;

    @InjectMocks
    ApprovalBoxService service;

    @Test
    @DisplayName("APV-001: 1건·다건 요약 문구와 approvable 여부를 올바르게 계산한다")
    void buildsSummaryAndApprovableFlag() {
        when(mapper.countApprovalBox(3L, "PENDING")).thenReturn(2L);
        when(mapper.selectApprovalBox(3L, "PENDING", 0, 20)).thenReturn(List.of(
                new ApprovalBoxRow(15L, 12L, "김직원", "영업1팀", BigDecimal.valueOf(33000), 1,
                        "SUBMITTED", "한식당 다온", "팀 점심 회의",
                        LocalDateTime.of(2026, 12, 1, 13, 5), null),
                new ApprovalBoxRow(16L, 3L, "김팀장", "영업1팀", BigDecimal.valueOf(50000), 3,
                        "SUBMITTED", "카페", "고객 미팅",
                        LocalDateTime.of(2026, 12, 1, 14, 0), null)));

        ApprovalBoxResponse result = service.list(3L, "PENDING", 1, 20);

        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).summary()).isEqualTo("한식당 다온 · 팀 점심 회의");
        assertThat(result.items().get(0).approvable()).isTrue();
        assertThat(result.items().get(1).summary()).isEqualTo("카페 외 2건 · 고객 미팅");
        assertThat(result.items().get(1).approvable()).isFalse();
    }

    @Test
    @DisplayName("APV-001: box 값이 PENDING/DONE이 아니면 400 INVALID_REQUEST")
    void rejectsInvalidBox() {
        assertThatThrownBy(() -> service.list(3L, "ALL", 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
}
