package com.cardsettlement.budget.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.cardsettlement.budget.domain.DepartmentBudget;
import com.cardsettlement.budget.dto.BudgetTransferRequest;
import com.cardsettlement.budget.dto.BudgetTransferResponse;
import com.cardsettlement.budget.mapper.BudgetTransferMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.common.idempotency.IdempotencyExecutor;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 부서 간 예산 이동. 두 부서 예산 행을 부서 코드 오름차순으로 잠근 뒤 잔액만 옮기고 이동 이력을 남김.
 */
@Service
public class BudgetTransferService {

    private static final Logger log = LoggerFactory.getLogger(BudgetTransferService.class);
    private static final Pattern MONTH_PATTERN = Pattern.compile("\\d{4}-\\d{2}");
    private static final DateTimeFormatter MONTH_DB = DateTimeFormatter.ofPattern("yyyyMM");

    private final BudgetTransferMapper budgetTransferMapper;
    private final IdempotencyExecutor idempotencyExecutor;
    private final Clock clock;

    public BudgetTransferService(BudgetTransferMapper budgetTransferMapper, IdempotencyExecutor idempotencyExecutor,
                                 Clock clock) {
        this.budgetTransferMapper = budgetTransferMapper;
        this.idempotencyExecutor = idempotencyExecutor;
        this.clock = clock;
    }

    /**
     * 같은 Idempotency-Key 재요청은 처음 응답(201)을 그대로 돌려주고 예산을 다시 옮기지 않음.
     */
    public ResponseEntity<?> transfer(IdempotencyRequest request, BudgetTransferRequest body) {
        return idempotencyExecutor.execute(request,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(move(body, request.loginId())));
    }

    /**
     * 보내는 부서 잔액 −, 받는 부서 잔액 +. 예산액(배정액)과 사용액은 그대로.
     * 잔액 검사는 두 행을 잠근 뒤에 함. 호출한 쪽 트랜잭션에서 실행.
     */
    BudgetTransferResponse move(BudgetTransferRequest body, String loginId) {
        // 트랜잭션 밖이면 문장마다 자동 커밋돼 잠금이 바로 풀림. 락 순서와 잔액 검사가 무의미해짐
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("예산 이동은 트랜잭션 안에서만");
        }
        String budgetMonth = parseMonth(body.month());
        String from = body.fromDepartmentCode();
        String to = body.toDepartmentCode();
        if (from.equals(to)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("toDepartmentCode", "보내는 부서와 달라야 합니다.")));
        }
        BigDecimal amount = body.amount();

        // 교착 방지. 이동 방향과 관계없이 부서 코드 오름차순으로 잠금. 결의 승인의 예산 차감(V10)도 같은 순서여야 함
        boolean fromFirst = from.compareTo(to) < 0;
        DepartmentBudget first = lock(fromFirst ? from : to, budgetMonth);
        DepartmentBudget second = lock(fromFirst ? to : from, budgetMonth);
        DepartmentBudget sender = fromFirst ? first : second;
        DepartmentBudget receiver = fromFirst ? second : first;

        // 잠근 뒤 읽은 잔액으로 판단. 잠그기 전 값이면 동시 이동이 같은 잔액을 두 번 씀
        if (sender.balanceAmount().compareTo(amount) < 0) {
            throw new BusinessException(ErrorCode.BUDGET_INSUFFICIENT);
        }

        updateBalance(from, budgetMonth, amount.negate(), loginId);
        updateBalance(to, budgetMonth, amount, loginId);
        long budgetTransferId = budgetTransferMapper.nextBudgetTransferId();
        budgetTransferMapper.insertBudgetTransfer(budgetTransferId, budgetMonth, from, to, amount, now(), loginId);

        return new BudgetTransferResponse(budgetTransferId, sender.balanceAmount().subtract(amount),
                receiver.balanceAmount().add(amount));
    }

    private DepartmentBudget lock(String departmentCode, String budgetMonth) {
        DepartmentBudget budget;
        try {
            budget = budgetTransferMapper.selectForUpdate(departmentCode, budgetMonth);
        } catch (CannotAcquireLockException e) {
            // WAIT 2 초과. Oracle 23ai는 ORA-00054, 이전 버전은 ORA-30006. 이 요청만 롤백, 같은 키로 재시도 가능
            log.warn("예산 행 락 대기 초과 부서={} 예산월={} traceId={}", departmentCode, budgetMonth,
                    TraceIdFilter.currentTraceId());
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        }
        if (budget == null) {
            throw new BusinessException(ErrorCode.BUDGET_NOT_FOUND);
        }
        return budget;
    }

    private void updateBalance(String departmentCode, String budgetMonth, BigDecimal delta, String loginId) {
        if (budgetTransferMapper.addBalance(departmentCode, budgetMonth, delta, loginId) != 1) {
            throw new IllegalStateException("잠근 예산 행을 갱신하지 못함 " + departmentCode + " " + budgetMonth);
        }
    }

    private String parseMonth(String month) {
        if (MONTH_PATTERN.matcher(month).matches()) {
            try {
                return YearMonth.parse(month).format(MONTH_DB);
            } catch (DateTimeParseException e) {
                // 아래 400으로
            }
        }
        throw new BusinessException(ErrorCode.INVALID_REQUEST,
                List.of(new ErrorResponse.FieldError("month", "YYYY-MM 형식이어야 합니다.")));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
