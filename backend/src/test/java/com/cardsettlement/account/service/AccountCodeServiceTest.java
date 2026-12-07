package com.cardsettlement.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.account.dto.AccountCodeListResponse;
import com.cardsettlement.account.mapper.AccountCodeMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;

@ExtendWith(MockitoExtension.class)
class AccountCodeServiceTest {

    @Mock
    AccountCodeMapper mapper;

    @InjectMocks
    AccountCodeService service;

    @Test
    @DisplayName("COM-001: type 미지정 시 기본값 EXPENSE 계정과목 목록을 반환한다")
    void defaultsToExpenseWhenTypeOmitted() {
        when(mapper.selectActiveAccountCodes("EXPENSE")).thenReturn(List.of(
                new AccountCodeListResponse.Item("811", "복리후생비", "EXPENSE"),
                new AccountCodeListResponse.Item("812", "여비교통비", "EXPENSE")));

        AccountCodeListResponse result = service.listActiveAccountCodes(null);

        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).accountCode()).isEqualTo("811");
    }

    @Test
    @DisplayName("COM-001: 허용되지 않은 type이면 400 INVALID_REQUEST(field: type)")
    void rejectsInvalidAccountType() {
        assertThatThrownBy(() -> service.listActiveAccountCodes("REVENUE"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("type");
                });
    }
}
