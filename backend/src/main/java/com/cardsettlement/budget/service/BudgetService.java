package com.cardsettlement.budget.service;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.budget.dto.BudgetListResponse;
import com.cardsettlement.budget.mapper.BudgetMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;

@Service
public class BudgetService {

    private static final Pattern MONTH_PATTERN = Pattern.compile("\\d{4}-\\d{2}");
    private static final DateTimeFormatter MONTH_DB = DateTimeFormatter.ofPattern("yyyyMM");

    private final BudgetMapper budgetMapper;

    public BudgetService(BudgetMapper budgetMapper) {
        this.budgetMapper = budgetMapper;
    }

    @Transactional(readOnly = true)
    public BudgetListResponse listByMonth(String month) {
        String budgetMonth = parseMonth(month);
        return new BudgetListResponse(budgetMapper.selectBudgetsByMonth(budgetMonth));
    }

    private String parseMonth(String month) {
        if (month == null || !MONTH_PATTERN.matcher(month).matches()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("month", "YYYY-MM 형식이어야 합니다.")));
        }
        try {
            return YearMonth.parse(month).format(MONTH_DB);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("month", "YYYY-MM 형식이어야 합니다.")));
        }
    }
}
