package com.cardsettlement.card.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.card.domain.MyCardTransactionRow;
import com.cardsettlement.card.dto.MyCardTransactionResponse;
import com.cardsettlement.card.mapper.CardTransactionQueryMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;

@Service
public class CardTransactionQueryService {

    private static final int MAX_SIZE = 100;

    private final CardTransactionQueryMapper cardTransactionQueryMapper;

    public CardTransactionQueryService(CardTransactionQueryMapper cardTransactionQueryMapper) {
        this.cardTransactionQueryMapper = cardTransactionQueryMapper;
    }

    @Transactional(readOnly = true)
    public MyCardTransactionResponse listMyTransactions(long memberId, LocalDate from, LocalDate to,
                                                        Boolean claimed, int page, int size) {
        validateQuery(from, to, page, size);

        LocalDateTime fromAt = from.atStartOfDay();
        LocalDateTime toExclusiveAt = to.plusDays(1).atStartOfDay();
        int offset = (page - 1) * size;

        long totalCount = cardTransactionQueryMapper.countMyTransactions(memberId, fromAt, toExclusiveAt, claimed);
        List<MyCardTransactionRow> rows = totalCount == 0
                ? List.of()
                : cardTransactionQueryMapper.selectMyTransactions(memberId, fromAt, toExclusiveAt, claimed, offset, size);
        return MyCardTransactionResponse.of(page, size, totalCount, rows);
    }

    private void validateQuery(LocalDate from, LocalDate to, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        if (from != null && to != null && from.isAfter(to)) {
            errors.add(new ErrorResponse.FieldError("to", "시작일 이후여야 합니다."));
        }
        if (page < 1) {
            errors.add(new ErrorResponse.FieldError("page", "1 이상이어야 합니다."));
        }
        if (size < 1 || size > MAX_SIZE) {
            errors.add(new ErrorResponse.FieldError("size", "1~100 범위여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, errors);
        }
    }
}
