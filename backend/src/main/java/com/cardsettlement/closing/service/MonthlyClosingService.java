package com.cardsettlement.closing.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.closing.batch.ClosingJobLauncher;
import com.cardsettlement.closing.domain.ClosingRun;
import com.cardsettlement.closing.dto.AllocationResultResponse;
import com.cardsettlement.closing.dto.ClosingStatusResponse;
import com.cardsettlement.closing.dto.ClosingStatusResponse.CardBillRecon;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.closing.mapper.ClosingRunMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.recon.mapper.CardBillReconMapper;

/**
 * 월 마감 시작·상태 조회·중단된 마감 재시작. 배부와 청구 대사·확정은 배치(ClosingJobLauncher)가 처리함.
 */
@Service
public class MonthlyClosingService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final int MAX_PAGE_SIZE = 100;

    private final ClosingRunMapper closingRunMapper;
    private final AllocationMapper allocationMapper;
    private final CardBillReconMapper cardBillReconMapper;
    private final ClosingJobLauncher closingJobLauncher;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public MonthlyClosingService(ClosingRunMapper closingRunMapper, AllocationMapper allocationMapper,
                                 CardBillReconMapper cardBillReconMapper,
                                 ClosingJobLauncher closingJobLauncher, PlatformTransactionManager transactionManager,
                                 Clock clock) {
        this.closingRunMapper = closingRunMapper;
        this.allocationMapper = allocationMapper;
        this.cardBillReconMapper = cardBillReconMapper;
        this.closingJobLauncher = closingJobLauncher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * 끝난 달만 마감. 실행 중이거나 확정된 달은 409. 불일치로 끝난 달은 회차를 올려 처음부터 다시 실행.
     * 실행 행을 커밋한 뒤 배치를 띄우므로, 배치 시작 전에 서버가 죽어도 기동 때 이어서 돌림.
     */
    public ClosingStatusResponse start(String month, String loginId) {
        YearMonth closingMonth = parseMonth(month);
        if (!closingMonth.isBefore(YearMonth.now(clock))) {
            throw new BusinessException(ErrorCode.INVALID_CLOSING_MONTH);
        }
        long closingRunId = transactionTemplate.execute(status -> createRun(closingMonth.format(MONTH), loginId));
        closingJobLauncher.launch(closingRunId);
        return status(closingMonth);
    }

    public ClosingStatusResponse status(String month) {
        return status(parseMonth(month));
    }

    public AllocationResultResponse allocations(String month, String departmentCode, int page, int size) {
        String closingMonth = parseMonth(month).format(MONTH);
        if (page < 1) {
            throw invalid("page", "1 이상이어야 합니다.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("size", "1 이상 " + MAX_PAGE_SIZE + " 이하여야 합니다.");
        }
        String department = departmentCode == null || departmentCode.isBlank() ? null : departmentCode;
        return AllocationResultResponse.of(allocationMapper.selectDepartmentSummary(closingMonth), page, size,
                allocationMapper.countResults(closingMonth, department),
                allocationMapper.selectResults(closingMonth, department, (page - 1) * size, size));
    }

    /**
     * 서버 기동 때 CLOSING으로 남은 실행을 처리 위치부터 이어서 돌림.
     */
    public void resumeStoppedRuns() {
        for (ClosingRun run : closingRunMapper.selectClosingRuns()) {
            resume(run.closingRunId());
        }
    }

    public void resume(long closingRunId) {
        ClosingRun run = closingRunMapper.selectRun(closingRunId);
        if (run == null || !run.isClosing()) {
            return;
        }
        closingJobLauncher.relaunch(closingRunId, run.jobExecutionId());
    }

    private long createRun(String closingMonth, String loginId) {
        // 진행 중인 승인·반대 분개가 커밋할 때까지 대기. 이 뒤의 전표 생성은 CLOSING을 보고 409·다음 주기로 미룸
        closingRunMapper.lockJournalEntryForClosingStart();
        String activeStatus = closingRunMapper.selectActiveStatus(closingMonth);
        if (ClosingRun.CLOSING.equals(activeStatus)) {
            throw new BusinessException(ErrorCode.CLOSING_IN_PROGRESS);
        }
        if (ClosingRun.CONFIRMED.equals(activeStatus)) {
            throw new BusinessException(ErrorCode.CLOSING_ALREADY_CONFIRMED);
        }
        long closingRunId = closingRunMapper.nextClosingRunId();
        int runNo = closingRunMapper.selectMaxRunNo(closingMonth) + 1;
        int targetCount = closingRunMapper.countEntries(closingMonth);
        try {
            closingRunMapper.insertRun(closingRunId, closingMonth, runNo, targetCount, now(), loginId);
        } catch (DuplicateKeyException e) {
            // 같은 달을 동시에 시작해 다른 요청이 먼저 CLOSING 행을 넣음
            throw new BusinessException(ErrorCode.CLOSING_IN_PROGRESS);
        }
        return closingRunId;
    }

    private ClosingStatusResponse status(YearMonth closingMonth) {
        List<ClosingRun> runs = closingRunMapper.selectRuns(closingMonth.format(MONTH));
        CardBillRecon recon = runs.isEmpty() || runs.get(0).isClosing()
                ? null : cardBillReconMapper.selectSummaryCount(runs.get(0).closingRunId());
        return ClosingStatusResponse.of(closingMonth, runs, recon);
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, List.of(new ErrorResponse.FieldError(field, message)));
    }

    public static YearMonth parseMonth(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("month", "YYYY-MM 형식으로 입력해 주세요.")));
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
