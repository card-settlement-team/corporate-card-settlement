package com.cardsettlement.account.service;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.account.dto.AccountCodeListResponse;
import com.cardsettlement.account.mapper.AccountCodeMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;

@Service
public class AccountCodeService {

    private static final String DEFAULT_TYPE = "EXPENSE";
    private static final Set<String> VALID_TYPES = Set.of("ASSET", "LIABILITY", "EXPENSE");

    private final AccountCodeMapper accountCodeMapper;

    public AccountCodeService(AccountCodeMapper accountCodeMapper) {
        this.accountCodeMapper = accountCodeMapper;
    }

    @Transactional(readOnly = true)
    public AccountCodeListResponse listActiveAccountCodes(String type) {
        String normalized = (type == null || type.isBlank()) ? DEFAULT_TYPE : type.trim();
        if (!VALID_TYPES.contains(normalized)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("type", "ASSET, LIABILITY, EXPENSE 중 하나여야 합니다.")));
        }
        return new AccountCodeListResponse(accountCodeMapper.selectActiveAccountCodes(normalized));
    }
}
